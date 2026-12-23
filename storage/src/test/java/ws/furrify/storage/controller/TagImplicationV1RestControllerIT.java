/*
 * furrify-storage-service - Furrify Workspace Project
 * Copyright © 2026 FurrifyWS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package ws.furrify.storage.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.json.JsonMapper;
import ws.furrify.core.entity.request.EntityIdRequest;
import ws.furrify.storage.StorageApplication;
import ws.furrify.storage.domain.book.Book;
import ws.furrify.storage.domain.book.BookRepository;
import ws.furrify.storage.domain.library.Library;
import ws.furrify.storage.domain.library.LibraryRepository;
import ws.furrify.storage.domain.tag.Tag;
import ws.furrify.storage.domain.tag.TagRepository;
import ws.furrify.storage.domain.tag.category.TagCategory;
import ws.furrify.storage.domain.tag.category.TagCategoryRepository;
import ws.furrify.storage.domain.tag.implication.TagImplication;
import ws.furrify.storage.domain.tag.implication.TagImplicationRepository;
import ws.furrify.storage.dto.tag.implication.TagImplicationDTO;
import ws.furrify.storage.dto.tag.implication.request.CreateTagImplicationRequest;
import ws.furrify.core.entity.request.EmptyPatchEntityRequestImpl;
import ws.furrify.testcore.config.AuthorizationTestConfig;
import ws.furrify.testcore.controller.BaseCrudControllerTest;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        classes = StorageApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT
)
public class TagImplicationV1RestControllerIT extends BaseCrudControllerTest<TagImplication, TagImplicationDTO, CreateTagImplicationRequest, EmptyPatchEntityRequestImpl<TagImplication, TagImplicationDTO>> {

    @Autowired
    private TagCategoryRepository tagCategoryRepository;

    @Autowired
    private TagRepository tagRepository;

    @Autowired
    private TagImplicationRepository tagImplicationRepository;

    @Autowired
    private BookRepository bookRepository;

    @Autowired
    private LibraryRepository libraryRepository;

    @Autowired
    protected TagImplicationV1RestControllerIT(JsonMapper jsonMapper) {
        super(jsonMapper);
    }

    @Override
    protected String getControllerPath() {
        return "/v1/tags/implications";
    }

    private Tag createTag() {
        TagCategory category = tagCategoryRepository.save(TagCategory.builder().hexColor("#3c3").name(randomName()).ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        return tagRepository.save(Tag.builder().category(category).name(randomName()).ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
    }

    private TagImplication createImplication(Tag narrower, Tag broader) {
        return tagImplicationRepository.save(TagImplication.builder().narrowerTag(narrower).broaderTag(broader).ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
    }

    private static CreateTagImplicationRequest buildImplicationRequest(Tag narrower, Tag broader) {
        CreateTagImplicationRequest request = new CreateTagImplicationRequest();
        request.setNarrowerTag(EntityIdRequest.builder().id(narrower.getId()).build());
        request.setBroaderTag(EntityIdRequest.builder().id(broader.getId()).build());
        return request;
    }

    private static String randomName() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private void assertCreateRejected(CreateTagImplicationRequest request) {
        given().header("Content-Type", "application/json").body(request)
                .when().post(basePath)
                .then().statusCode(greaterThanOrEqualTo(400));
    }

    @Override
    @Test
    protected void testCreate() {
        Tag narrower = createTag();
        Tag broader = createTag();

        TagImplicationDTO created = super.create(buildImplicationRequest(narrower, broader));

        assertAll(() -> {
            assertEquals(narrower.getId(), created.getNarrowerTag().getId());
            assertEquals(broader.getId(), created.getBroaderTag().getId());
        });
    }

    @Test
    void invalidImplicationsAreRejected() {
        Tag urban = createTag();
        Tag fantasy = createTag();
        Tag fiction = createTag();
        createImplication(urban, fantasy);
        createImplication(fantasy, fiction);

        assertCreateRejected(buildImplicationRequest(urban, urban));
        assertCreateRejected(buildImplicationRequest(urban, fantasy)); // duplicate
        assertCreateRejected(buildImplicationRequest(fiction, urban)); // cycle: fiction -> urban -> fantasy -> fiction
        Set<UUID> tags = Set.of(urban.getId(), fantasy.getId(), fiction.getId());
        assertEquals(2, tagImplicationRepository.findAll().stream().filter(link -> tags.contains(link.getNarrowerTag().getId())).count(),
                "only the two links made here");
    }

    @Test
    void booksWithTheNarrowerTagGetEveryBroaderOneImplied() throws InterruptedException {
        Tag classic = createTag();
        Tag urban = createTag();
        Tag fantasy = createTag();
        createImplication(urban, fantasy);
        Library library = libraryRepository.save(Library.builder().title("Test library").ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        Book book = bookRepository.save(Book.builder().title("Test book").descriptionHtml("Desc").shortDescriptionHtml("short")
                .library(library).tags(List.of(classic)).chapters(List.of()).ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());

        super.create(buildImplicationRequest(classic, urban));
        assertEquals(Set.of(urban.getId(), fantasy.getId()), awaitImpliedTags(book.getId(), 2), "the chain is followed");

        TagImplication direct = tagImplicationRepository.findAll().stream()
                .filter(link -> link.getNarrowerTag().getId().equals(classic.getId())).findFirst().orElseThrow();
        super.delete(direct.getId());
        assertEquals(Set.of(), awaitImpliedTags(book.getId(), 0), "the link gone, the implied tags go");
    }

    // Implied tags are refreshed asynchronously after commit.
    private Set<UUID> awaitImpliedTags(UUID bookId, int expected) throws InterruptedException {
        Set<UUID> implied = Set.of();
        for (int attempt = 0; attempt < 50; attempt++) {
            Book book = bookRepository.findById(bookId).orElseThrow();
            implied = book.getImpliedTags() == null ? Set.of() : book.getImpliedTags().stream().map(Tag::getId).collect(Collectors.toSet());
            if (implied.size() == expected) break;
            Thread.sleep(100);
        }
        return implied;
    }

    @Override
    @Test
    protected void testFindById() {
        TagImplication link = createImplication(createTag(), createTag());

        TagImplicationDTO found = super.findById(link.getId());

        assertEquals(link.getId(), found.getId());
    }

    @Override
    @Test
    protected void testFindAll() {
        createImplication(createTag(), createTag());
        createImplication(createTag(), createTag());

        Page<TagImplicationDTO> links = super.findAll(PageRequest.of(0, 10));

        assertEquals(2, links.getContent().size());
    }

    @Override
    @Test
    protected void testPatch() {
        TagImplication link = createImplication(createTag(), createTag());

        given().header("Content-Type", "application/json").pathParam("id", link.getId()).body(new EmptyPatchEntityRequestImpl<>())
                .when().patch(basePath + "/{id}")
                .then().statusCode(greaterThanOrEqualTo(400));
    }

    @Override
    @Test
    protected void testDelete() {
        TagImplication link = createImplication(createTag(), createTag());

        assertDoesNotThrow(() -> super.delete(link.getId()));
        assertFalse(tagImplicationRepository.existsById(link.getId()));
    }

    @Override
    @Test
    protected void testCreateBulk() {
        List<TagImplicationDTO> created = super.createBulk(List.of(buildImplicationRequest(createTag(), createTag()), buildImplicationRequest(createTag(), createTag())));

        assertEquals(2, created.size());
    }

    @Override
    @Test
    protected void testPatchBulk() {
        // Implications are immutable; see testPatch.
    }

    @Override
    @Test
    protected void testDeleteBulk() {
        TagImplication first = createImplication(createTag(), createTag());
        TagImplication second = createImplication(createTag(), createTag());

        assertDoesNotThrow(() -> super.deleteBulk(List.of(first.getId(), second.getId())));
    }
}
