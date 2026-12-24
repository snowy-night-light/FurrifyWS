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
package ws.furrify.storage.service.tag;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;
import ws.furrify.storage.StorageApplication;
import ws.furrify.storage.domain.book.Book;
import ws.furrify.storage.domain.book.BookRepository;
import ws.furrify.storage.domain.library.Library;
import ws.furrify.storage.domain.library.LibraryRepository;
import ws.furrify.storage.domain.tag.Tag;
import ws.furrify.storage.domain.tag.TagRepository;
import ws.furrify.storage.domain.tag.alias.TagAliasRepository;
import ws.furrify.storage.domain.tag.category.TagCategory;
import ws.furrify.storage.domain.tag.category.TagCategoryRepository;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecision;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecisionRepository;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeStatus;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeVerdict;
import ws.furrify.storage.domain.tag.implication.TagImplicationRepository;
import ws.furrify.storage.dto.book.request.DescriptionTagCandidateRequest;
import ws.furrify.storage.dto.tag.dedupe.TagDedupeWorkDTO;
import ws.furrify.storage.dto.tag.dedupe.request.TagDedupeDecisionRequest;
import ws.furrify.storage.service.book.BookEntityService;
import ws.furrify.storage.service.tag.dedupe.TagDedupeEntityService;
import ws.furrify.testcore.config.AuthorizationTestConfig;
import ws.furrify.testcore.controller.BaseControllerTest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = StorageApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class TagDedupeWorkIT extends BaseControllerTest {

    @Autowired
    protected TagDedupeWorkIT(JsonMapper jsonMapper) {
        super(jsonMapper);
    }

    @Override
    protected String getControllerPath() {
        return "/v1/libraries/{libraryId}/tag-dedupe";
    }

    @Autowired
    private TagDedupeEntityService tagDedupeEntityService;
    @Autowired
    private BookEntityService bookEntityService;
    @Autowired
    private LibraryRepository libraryRepository;
    @Autowired
    private BookRepository bookRepository;
    @Autowired
    private TagCategoryRepository tagCategoryRepository;
    @Autowired
    private TagDedupeDecisionRepository decisionRepository;
    @Autowired
    private TagRepository tagRepository;
    @Autowired
    private TagAliasRepository tagAliasRepository;
    @Autowired
    private TagImplicationRepository tagImplicationRepository;

    @Test
    void undecidedNamesAreGivenToTheWorker() {
        Library library = libraryRepository.save(Library.builder().title("Dedupe library").tagDedupeEnabled(true)
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        bookRepository.save(Book.builder().title("Book").descriptionHtml("Desc").shortDescriptionHtml("short").library(library)
                .descriptionTagCandidates(new ArrayList<>(List.of("dark fantasy", "book club"))).chapters(List.of())
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());

        assertEquals(1, tagDedupeEntityService.findLibrariesWithWork(500).stream()
                .filter(found -> found.getLibraryId().equals(library.getId())).count(), "the scheduler sees it");
        TagDedupeWorkDTO work = tagDedupeEntityService.getPendingWork(library.getId(), 300);
        assertEquals(2, work.getCandidates().size(), "and the worker gets its names");

        String json = io.restassured.RestAssured.given().queryParam("limit", 300)
                .when().get("/v1/libraries/" + library.getId() + "/tag-dedupe/work")
                .then().statusCode(200).extract().asString();
        assertTrue(json.contains("\"dark fantasy\"") && json.contains("\"book club\""), "the endpoint sends them too: " + json);
    }

    @Test
    void aNameCanMatchAMoreCommonNameThatBecomesATagOnApproval() {
        Library library = libraryRepository.save(Library.builder().title("Name match library").tagDedupeEnabled(true)
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        for (List<String> names : List.of(List.of("mythosq", "mythq"), List.of("mythosq"))) {
            bookRepository.save(Book.builder().title("Book").descriptionHtml("Desc").shortDescriptionHtml("short").library(library)
                    .descriptionTagCandidates(new ArrayList<>(names)).chapters(List.of())
                    .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        }
        TagDedupeWorkDTO work = tagDedupeEntityService.getPendingWork(library.getId(), 300);
        assertEquals("mythosq", work.getCommonNames().getFirst().getName(), "the most common name comes first");

        TagDedupeDecisionRequest request = new TagDedupeDecisionRequest();
        request.setCandidateName("mythq");
        request.setMatchedName("mythosq");
        request.setVerdict(TagDedupeVerdict.ALIAS);
        request.setConfidence(0.85);
        request.setAutoApply(false);
        tagDedupeEntityService.recordDecisions(library.getId(), List.of(request));
        TagDedupeDecision decision = decisionRepository.findByLibraryAndCandidate(library.getId(), "mythq").orElseThrow();
        assertEquals(TagDedupeStatus.PENDING_REVIEW, decision.getStatus(), "a name match the worker isn't sure of waits for review");
        assertEquals("mythosq", decision.getTagName());

        TagCategory category = tagCategoryRepository.save(TagCategory.builder().name("Name match category").hexColor("#123456")
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        io.restassured.RestAssured.given().contentType("application/json")
                .body("{\"status\":\"APPROVED\",\"categoryId\":\"" + category.getId() + "\"}")
                .when().patch("/v1/tags/dedupe-decisions/" + decision.getId())
                .then().statusCode(200);

        var tag = tagRepository.findByName("mythosq").orElseThrow();
        assertEquals(library.getId(), tag.getLibrary().getId(), "the name became a tag of the library");
        assertEquals(category.getId(), tag.getCategory().getId(), "in the category the user chose");
        assertEquals(tag.getId(), tagAliasRepository.findByAliasText("mythq").orElseThrow().getTargetTag().getId(),
                "and the rarer name an alias of it");
        assertEquals(TagDedupeStatus.APPLIED, decisionRepository.findById(decision.getId()).orElseThrow().getStatus());
    }

    @Test
    void aSureNameMatchMakesTheCommonNameATagInTheSuggestedCategory() {
        Library library = libraryRepository.save(Library.builder().title("Auto name match library").tagDedupeEnabled(true)
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        bookRepository.save(Book.builder().title("Book").descriptionHtml("Desc").shortDescriptionHtml("short").library(library)
                .descriptionTagCandidates(new ArrayList<>(List.of("book clubz", "bookclubz"))).chapters(List.of())
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());

        TagDedupeDecisionRequest request = new TagDedupeDecisionRequest();
        request.setCandidateName("book clubz");
        request.setMatchedName("bookclubz");
        request.setSuggestedCategory("Placesq");
        request.setVerdict(TagDedupeVerdict.ALIAS);
        request.setConfidence(1.0);
        request.setAutoApply(true);
        tagDedupeEntityService.recordDecisions(library.getId(), List.of(request));

        TagDedupeDecision decision = decisionRepository.findByLibraryAndCandidate(library.getId(), "book clubz").orElseThrow();
        assertEquals(TagDedupeStatus.APPLIED, decision.getStatus());
        var tag = tagRepository.findByName("bookclubz").orElseThrow();
        assertEquals(tag.getId(), decision.getTagId());
        assertEquals("Placesq", tag.getCategory().getName());
        assertTrue(tag.isCreatedFromDescription());
        assertEquals(library.getId(), tag.getCategory().getLibrary().getId(), "the category is the library's");
        assertEquals(tag.getId(), tagAliasRepository.findByAliasText("book clubz").orElseThrow().getTargetTag().getId());
    }

    @Test
    void aNewTagGoesInAnExistingCategoryWhateverItsCase() {
        Library library = saveLibrary("Existing category library");
        Tag tag = saveTag("existingq", library);

        Tag made = recordAutoAppliedNewTag(library, "weatherq stormz", "weatherq storm", "EXISTINGQ Category");

        assertEquals(tag.getCategory().getId(), made.getCategory().getId());
        assertTrue(tagDedupeEntityService.getPendingWork(library.getId(), 300).getCategories().isEmpty(), "no names to look at, so nothing is sent");
    }

    @Test
    void aCategoryNameOfAnotherUserIsMadeUniqueAndReused() {
        tagCategoryRepository.save(TagCategory.builder().name("Takenq").hexColor("#123456").ownerId(java.util.UUID.randomUUID()).build());
        Library library = saveLibrary("Taken category library");

        Tag first = recordAutoAppliedNewTag(library, "firstq namez", "firstq name", "Takenq");
        Tag second = recordAutoAppliedNewTag(library, "secondq namez", "secondq name", "Takenq");

        assertEquals("Takenq (Taken category library)", first.getCategory().getName());
        assertEquals(first.getCategory().getId(), second.getCategory().getId());
    }

    @Test
    void anApprovalWithoutACategoryUsesTheSuggestedOneOrOthers() {
        Library library = saveLibrary("Suggested category library");
        TagDedupeDecision suggested = savePendingDecision(library, "moodq one", TagDedupeVerdict.ALIAS, null);
        suggested.setSuggestedCategory("Moodsq");
        decisionRepository.save(suggested);
        approve(suggested, ",\"name\":\"moodq\"", 200);
        assertEquals("Moodsq", tagRepository.findByName("moodq").orElseThrow().getCategory().getName());

        TagDedupeDecision unknown = savePendingDecision(library, "unknownq one", TagDedupeVerdict.ALIAS, null);
        approve(unknown, ",\"name\":\"unknownq\"", 200);
        assertTrue(tagRepository.findByName("unknownq").orElseThrow().getCategory().getName().startsWith("Others"), "with the library's title when another has it");
    }

    @Test
    void tagsMadeFromDescriptionsAreFlaggedAndCanBeFiltered() {
        Library library = saveLibrary("Flag library");
        Tag broader = saveTag("flagq", library);
        recordAutoAppliedImplies(library, "narrow flagq", broader, List.of(), null);

        assertTrue(tagRepository.findByName("narrow flagq").orElseThrow().isCreatedFromDescription());
        String spec = java.util.Base64.getUrlEncoder().encodeToString(
                ("createdFromDescription = true && library.id = " + library.getId()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        io.restassured.RestAssured.given().header("Furrify-Spec", spec).when().get("/v1/tags")
                .then().statusCode(200)
                .body("content.name", org.hamcrest.Matchers.contains("narrow flagq"))
                .body("content.createdFromDescription", org.hamcrest.Matchers.contains(true));
        assertEquals(false, broader.isCreatedFromDescription());
    }

    @Test
    void anApprovalCanNameTheNarrowerTagAndTheNameBecomesItsAlias() {
        Library library = saveLibrary("Renamed kind library");
        Tag broader = saveTag("genreq", library);
        TagDedupeDecision decision = savePendingDecision(library, "fantasyq themes", TagDedupeVerdict.IMPLIES, broader);

        approve(decision, ",\"name\":\"fantasyq\"", 200);

        Tag narrower = tagRepository.findByName("fantasyq").orElseThrow();
        assertTrue(tagImplicationRepository.existsByNarrowerTagIdAndBroaderTagId(narrower.getId(), broader.getId()));
        assertTrue(tagRepository.findByName("fantasyq themes").isEmpty(), "the name with extra words is no tag");
        assertEquals(narrower.getId(), tagAliasRepository.findByAliasText("fantasyq themes").orElseThrow().getTargetTag().getId());
    }

    @Test
    void anApprovalCanSwitchBetweenAliasAndKindOf() {
        Library library = saveLibrary("Switched verdict library");
        Tag tag = saveTag("dramaq", library);

        TagDedupeDecision kind = savePendingDecision(library, "deep dramaq", TagDedupeVerdict.IMPLIES, tag);
        approve(kind, ",\"verdict\":\"ALIAS\"", 200);
        assertEquals(tag.getId(), tagAliasRepository.findByAliasText("deep dramaq").orElseThrow().getTargetTag().getId());
        assertTrue(tagRepository.findByName("deep dramaq").isEmpty());
        assertEquals(TagDedupeVerdict.ALIAS, decisionRepository.findById(kind.getId()).orElseThrow().getVerdict(), "the choice is kept");

        TagDedupeDecision alias = savePendingDecision(library, "lightq dramaq", TagDedupeVerdict.ALIAS, tag);
        approve(alias, ",\"verdict\":\"IMPLIES\"", 200);
        Tag narrower = tagRepository.findByName("lightq dramaq").orElseThrow();
        assertTrue(tagImplicationRepository.existsByNarrowerTagIdAndBroaderTagId(narrower.getId(), tag.getId()));
    }

    @Test
    void anApprovalCanNameTheNewTagOfAnAliasExactly() {
        Library library = saveLibrary("Named alias library");
        Tag other = saveTag("otherq", library);
        TagDedupeDecision decision = savePendingDecision(library, "campzq trip", TagDedupeVerdict.ALIAS, null);

        approve(decision, ",\"name\":\"campsq\",\"categoryId\":\"" + other.getCategory().getId() + "\"", 200);

        Tag created = tagRepository.findByName("campsq").orElseThrow();
        assertEquals(created.getId(), tagAliasRepository.findByAliasText("campzq trip").orElseThrow().getTargetTag().getId());
        assertEquals("campsq", decisionRepository.findById(decision.getId()).orElseThrow().getTagName());
    }

    @Test
    void aNewTagNameThatIsAnAliasUsesTheTagOfThatAlias() {
        Library library = saveLibrary("Alias name library");
        Tag gale = saveTag("galeq", library);
        approve(savePendingDecision(library, "big galeq", TagDedupeVerdict.ALIAS, gale), "", 200);

        approve(savePendingDecision(library, "bigger galeq", TagDedupeVerdict.ALIAS, null), ",\"name\":\"big galeq\"", 200);

        assertTrue(tagRepository.findByName("big galeq").isEmpty(), "no tag of the alias's name");
        assertEquals(gale.getId(), tagAliasRepository.findByAliasText("bigger galeq").orElseThrow().getTargetTag().getId());
    }

    @Test
    void aNewTagNameTakenInAnotherLibraryIsRefused() {
        saveTag("elsewhereq", saveLibrary("Library with the name"));
        Library library = saveLibrary("Library without the name");

        approve(savePendingDecision(library, "some elsewhereq", TagDedupeVerdict.ALIAS, null), ",\"name\":\"elsewhereq\"", 400);
    }

    @Test
    void wrongNameAndVerdictChoicesAreRefusedAndChangeNothing() {
        Library library = saveLibrary("Refused choice library");
        Tag tag = saveTag("refusedq", library);
        TagDedupeDecision decision = savePendingDecision(library, "some refusedq", TagDedupeVerdict.IMPLIES, tag);

        approve(decision, ",\"verdict\":\"NO_MATCH\"", 400);
        approve(decision, ",\"verdict\":\"ALIAS\",\"name\":\"newq\"", 400);
        approve(decision, ",\"name\":\"!!!\"", 400);
        approve(decision, ",\"name\":\"refusedq\"", 400);
        patch(decision, "{\"status\":\"REJECTED\",\"verdict\":\"ALIAS\"}", 400);
        assertEquals(TagDedupeStatus.PENDING_REVIEW, decisionRepository.findById(decision.getId()).orElseThrow().getStatus());

        patch(decision, "{\"status\":\"REJECTED\"}", 200);
        assertEquals(TagDedupeStatus.REJECTED, decisionRepository.findById(decision.getId()).orElseThrow().getStatus());
    }

    @Test
    void aNameOfSeveralTagsGivesItsBooksEachOfThem() {
        Library library = saveLibrary("Several tags library");
        Tag first = saveTag("sparkq", library);
        UUID bookId = saveBook(library, "glowq and sparkq");

        TagDedupeDecision applied = recordAutoAppliedImplies(library, "glowq and sparkq", first, List.of("glowq"), null);

        assertEquals(TagDedupeStatus.APPLIED, applied.getStatus());
        Tag made = tagRepository.findByName("glowq").orElseThrow();
        assertEquals("Playsq", made.getCategory().getName(), "the missing tag is made in its suggested category");
        assertTrue(made.isCreatedFromDescription());
        assertTrue(tagRepository.findByName("glowq and sparkq").isEmpty(), "there is no tag of both");
        awaitBookDescriptionTags(bookId, "sparkq", "glowq");
    }

    @Test
    void aBookReadLaterGetsTheTagsOfASplitName() {
        Library library = saveLibrary("Later book library");
        Tag first = saveTag("pinkq", library);
        saveTag("humorq", library);
        // "humorq" isn't in the candidate name, so it can only come from the decision.
        recordAutoAppliedImplies(library, "lots of pinkq jokes", first, List.of("humorq"), null);

        UUID taskId = UUID.randomUUID();
        UUID bookId = bookRepository.save(Book.builder().title("Book").descriptionHtml("Desc").shortDescriptionHtml("short").library(library)
                .chapters(List.of()).activeDescriptionTagTaskId(taskId).ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build()).getId();
        DescriptionTagCandidateRequest found = new DescriptionTagCandidateRequest();
        found.setName("lots of pinkq jokes");
        found.setKeepIfUnmatched(true);
        assertTrue(bookEntityService.applyDescriptionTags(bookId, taskId, null, List.of(found)));

        awaitBookDescriptionTags(bookId, "humorq", "pinkq");
    }

    @Test
    void aSplitWhoseTagNameIsTakenWaitsForReviewAndMakesNothing() {
        Library library = saveLibrary("Taken part library");
        Tag first = saveTag("partq", library);
        tagRepository.save(Tag.builder().name("foreignq").category(first.getCategory()).ownerId(UUID.randomUUID()).build());

        TagDedupeDecision decision = recordAutoAppliedImplies(library, "partq newpartq foreignq", first, List.of("newpartq", "foreignq"), null);

        assertEquals(TagDedupeStatus.PENDING_REVIEW, decision.getStatus());
        assertTrue(tagRepository.findByName("newpartq").isEmpty(), "nothing is made halfway");
        approve(decision, ",\"name\":\"partq newpartq\"", 400);
        String refused = io.restassured.RestAssured.given().contentType("application/json")
                .body("{\"status\":\"APPROVED\"}")
                .when().patch("/v1/tags/dedupe-decisions/" + decision.getId())
                .then().statusCode(400).extract().asString();
        assertTrue(refused.contains("'foreignq' is already used in another library"), refused);
        approve(decision, ",\"otherTagNames\":[\"newpartq\"]", 200);
        assertTrue(tagRepository.findByName("newpartq").orElseThrow().getCategory().getName().startsWith("Others"));
    }

    @Test
    void serviceTokenDecisionsAndCreatedTagsKeepTheLibraryOwner() {
        Library library = saveLibrary("Service owner library");
        UUID serviceAccountId = UUID.randomUUID();
        var previous = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        try {
            ws.furrify.core.utils.SecurityContextUtils.mockFeignClientSecurityContext(serviceAccountId);
            TagDedupeDecisionRequest request = new TagDedupeDecisionRequest();
            request.setCandidateName("svc aliasq");
            request.setMatchedName("svc tagq");
            request.setSuggestedCategory("Svc Categoryq");
            request.setVerdict(TagDedupeVerdict.ALIAS);
            request.setConfidence(1.0);
            request.setAutoApply(true);
            tagDedupeEntityService.recordDecisions(library.getId(), List.of(request));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(previous);
        }

        TagDedupeDecision decision = decisionRepository.findByLibraryAndCandidate(library.getId(), "svc aliasq").orElseThrow();
        Tag created = tagRepository.findByName("svc tagq").orElseThrow();
        var alias = tagAliasRepository.findByAliasText("svc aliasq").orElseThrow();
        assertEquals(library.getOwnerId(), decision.getOwnerId());
        assertEquals(library.getOwnerId(), created.getOwnerId());
        assertEquals(library.getOwnerId(), created.getCategory().getOwnerId());
        assertEquals(library.getOwnerId(), alias.getOwnerId());
    }

    @Test
    void splitReusesLegacyMismatchedOwnerTagInSameLibraryAndSkipsSelfAlias() {
        Library library = saveLibrary("Legacy owner split library");
        Tag primary = saveTag("primaryq", library);
        Tag mismatched = tagRepository.save(Tag.builder().name("legacyq").category(primary.getCategory())
                .library(library).ownerId(UUID.randomUUID()).createdFromDescription(true).build());

        TagDedupeDecision selfAliasDecision = savePendingDecision(library, "primaryq", TagDedupeVerdict.ALIAS, primary);
        approve(selfAliasDecision, "", 200);
        assertTrue(tagAliasRepository.findByAliasText("primaryq").isEmpty(), "a tag must not alias itself");

        TagDedupeDecision split = savePendingDecision(library, "and primaryq legacyq", TagDedupeVerdict.IMPLIES, primary);
        split.setOtherTagNames(List.of("legacyq"));
        decisionRepository.save(split);
        approve(split, "", 200);
        assertEquals(TagDedupeStatus.APPLIED, decisionRepository.findById(split.getId()).orElseThrow().getStatus());
        assertEquals(mismatched.getId(), tagRepository.findByName("legacyq").orElseThrow().getId());
    }

    @Test
    void anApprovalCanLeaveOutTheOtherTags() {
        Library library = saveLibrary("Left out library");
        Tag first = saveTag("keptq", library);
        TagDedupeDecision decision = savePendingDecision(library, "keptq junkq", TagDedupeVerdict.IMPLIES, first);
        decision.setOtherTagNames(List.of("junkq"));
        decisionRepository.save(decision);

        approve(decision, ",\"otherTagNames\":[]", 200);

        assertTrue(tagRepository.findByName("keptq junkq").isPresent());
        assertTrue(tagRepository.findByName("junkq").isEmpty());
        assertEquals(List.of(), decisionRepository.findById(decision.getId()).orElseThrow().getOtherTagNames());
    }

    @Test
    void theNarrowerTagGetsTheNameReadFromTheCandidate() {
        Library library = saveLibrary("Read name library");
        Tag broader = saveTag("usageq", library);

        TagDedupeDecision applied = recordAutoAppliedImplies(library, "magicq usuageq", broader, List.of(), "magicq usageq");

        assertEquals(TagDedupeStatus.APPLIED, applied.getStatus());
        Tag narrower = tagRepository.findByName("magicq usageq").orElseThrow();
        assertTrue(tagRepository.findByName("magicq usuageq").isEmpty());
        assertEquals(narrower.getId(), tagAliasRepository.findByAliasText("magicq usuageq").orElseThrow().getTargetTag().getId());
    }

    @Test
    void anApprovalCanMakeTheTagAKindOfTheName() {
        Library library = saveLibrary("Reversed library");
        Tag strong = saveTag("strong breezeq", library);
        TagDedupeDecision decision = savePendingDecision(library, "and breezeq", TagDedupeVerdict.IMPLIES, strong);

        approve(decision, ",\"reversed\":true,\"verdict\":\"ALIAS\"", 400);
        patch(decision, "{\"status\":\"REJECTED\",\"reversed\":true}", 400);
        approve(decision, ",\"reversed\":true,\"name\":\"breezeq\"", 200);

        Tag broader = tagRepository.findByName("breezeq").orElseThrow();
        assertTrue(tagImplicationRepository.existsByNarrowerTagIdAndBroaderTagId(strong.getId(), broader.getId()));
        assertEquals(broader.getId(), tagAliasRepository.findByAliasText("and breezeq").orElseThrow().getTargetTag().getId());
        TagDedupeDecision applied = decisionRepository.findById(decision.getId()).orElseThrow();
        assertEquals(TagDedupeStatus.APPLIED, applied.getStatus());
        assertEquals(broader.getId(), applied.getTagId(), "the name is that tag now");
        assertEquals("breezeq", applied.getTagName());
        assertEquals(TagDedupeVerdict.ALIAS, applied.getVerdict());

        // Adding the reverse direction would create a cycle.
        approve(savePendingDecision(library, "the breezeq", TagDedupeVerdict.IMPLIES, strong), ",\"name\":\"breezeq\"", 400);
    }

    @Test
    void aKindOfNameThatIsAnAliasUsesTheTagOfThatAlias() {
        Library library = saveLibrary("Alias kind library");
        Tag weather = saveTag("weatherq", library);
        Tag gust = saveTag("gustq", library);
        approve(savePendingDecision(library, "sudden windq", TagDedupeVerdict.ALIAS, gust), "", 200);

        approve(savePendingDecision(library, "sud windq", TagDedupeVerdict.IMPLIES, weather), ",\"name\":\"sudden windq\"", 200);

        assertTrue(tagImplicationRepository.existsByNarrowerTagIdAndBroaderTagId(gust.getId(), weather.getId()));
        assertEquals(gust.getId(), tagAliasRepository.findByAliasText("sud windq").orElseThrow().getTargetTag().getId());

        // Both names already resolve to "gustq"; only the implication link is missing.
        Tag sky = saveTag("skyq", library);
        tagAliasRepository.save(ws.furrify.storage.domain.tag.alias.TagAlias.builder().alias("sharp windq").targetTag(gust)
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        approve(savePendingDecision(library, "sharp windq", TagDedupeVerdict.IMPLIES, sky), ",\"reversed\":true,\"name\":\"sudden windq\"", 200);
        assertTrue(tagImplicationRepository.existsByNarrowerTagIdAndBroaderTagId(sky.getId(), gust.getId()));
    }

    @Test
    void aRefusedKindOfSaysWhy() {
        Library library = saveLibrary("Reasons library");
        Tag rain = saveTag("rainq", library);
        saveTag("drizzleq", library);
        saveTag("hailq", saveLibrary("Reasons other library"));

        TagDedupeDecision decision = savePendingDecision(library, "drizzleq", TagDedupeVerdict.IMPLIES, rain);
        assertRefused(decision, "light rainq", "'drizzleq' already means the tag 'drizzleq'");
        assertRefused(decision, "rainq", "'drizzleq' already means the tag 'drizzleq'");
        assertRefused(decision, "hailq", "'hailq' is already used in another library");
        approve(decision, ",\"name\":\"drizzleq\"", 200);
        assertRefused(savePendingDecision(library, "the rainq", TagDedupeVerdict.IMPLIES, rain), "rainq", "a tag can't be a kind of itself");
    }

    private void assertRefused(TagDedupeDecision decision, String name, String reason) {
        String json = io.restassured.RestAssured.given().contentType("application/json").body("{\"status\":\"APPROVED\",\"name\":\"" + name + "\"}")
                .when().patch("/v1/tags/dedupe-decisions/" + decision.getId()).then().statusCode(400).extract().asString();
        assertTrue(json.contains(reason), json);
    }

    @Test
    void anExistingTagWrittenWithSeparatorsIsReusedAsTheNarrowerTag() {
        Library library = saveLibrary("Separator library");
        Tag weather = saveTag("weather", library);
        Tag strongWind = saveTag("strong_wind", library);
        TagDedupeDecision decision = savePendingDecision(library, "and strong wind", TagDedupeVerdict.IMPLIES, weather);

        approve(decision, ",\"name\":\"strong_wind\"", 200);

        assertTrue(tagRepository.findByName("strong wind").isEmpty(), "no second tag");
        assertEquals(strongWind.getId(), tagAliasRepository.findByAliasText("and strong wind").orElseThrow().getTargetTag().getId());
    }

    private Tag recordAutoAppliedNewTag(Library library, String candidate, String matchedName, String category) {
        TagDedupeDecisionRequest request = new TagDedupeDecisionRequest();
        request.setCandidateName(candidate);
        request.setMatchedName(matchedName);
        request.setSuggestedCategory(category);
        request.setVerdict(TagDedupeVerdict.ALIAS);
        request.setConfidence(1.0);
        request.setAutoApply(true);
        tagDedupeEntityService.recordDecisions(library.getId(), List.of(request));
        return tagRepository.findByName(matchedName).orElseThrow();
    }

    private TagDedupeDecision recordAutoAppliedImplies(Library library, String candidate, Tag tag, List<String> otherTagNames, String suggestedName) {
        TagDedupeDecisionRequest request = new TagDedupeDecisionRequest();
        request.setCandidateName(candidate);
        request.setTagId(tag.getId());
        request.setVerdict(TagDedupeVerdict.IMPLIES);
        request.setConfidence(1.0);
        request.setAutoApply(true);
        request.setOtherTagNames(otherTagNames);
        request.setOtherTagCategories(java.util.Map.of("glowq", "Playsq"));
        request.setSuggestedName(suggestedName);
        tagDedupeEntityService.recordDecisions(library.getId(), List.of(request));
        return decisionRepository.findByLibraryAndCandidate(library.getId(), candidate).orElseThrow();
    }

    private UUID saveBook(Library library, String candidate) {
        return bookRepository.save(Book.builder().title("Book").descriptionHtml("Desc").shortDescriptionHtml("short").library(library)
                .descriptionTagCandidates(new ArrayList<>(List.of(candidate))).chapters(List.of())
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build()).getId();
    }

    /** Polls until async post-commit tag promotion updates the book. */
    private void awaitBookDescriptionTags(UUID bookId, String... tagNames) {
        List<String> found = List.of();
        for (int i = 0; i < 50 && !found.equals(List.of(tagNames)); i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            String json = io.restassured.RestAssured.get("/v1/books/" + bookId).then().statusCode(200).extract().asString();
            found = io.restassured.path.json.JsonPath.from(json).getList("descriptionTags.name", String.class).stream().sorted().toList();
            assertTrue(i < 49 || !json.contains("descriptionTagCandidates\":[\""), json);
        }
        assertEquals(List.of(tagNames), found);
    }

    private Library saveLibrary(String title) {
        return libraryRepository.save(Library.builder().title(title).tagDedupeEnabled(true)
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
    }

    private Tag saveTag(String name, Library library) {
        TagCategory category = tagCategoryRepository.save(TagCategory.builder().name(name + " category").hexColor("#123456")
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
        return tagRepository.save(Tag.builder().name(name).category(category).library(library)
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
    }

    /** Uses "unnamedq" when {@code tag} is null to simulate an unmatched candidate name. */
    private TagDedupeDecision savePendingDecision(Library library, String candidate, TagDedupeVerdict verdict, Tag tag) {
        return decisionRepository.save(TagDedupeDecision.builder().libraryId(library.getId()).candidateName(candidate)
                .verdict(verdict).status(TagDedupeStatus.PENDING_REVIEW)
                .tagId(tag != null ? tag.getId() : null).tagName(tag != null ? tag.getName() : "unnamedq")
                .ownerId(AuthorizationTestConfig.MOCK_SUBJECT_ID).build());
    }

    private void approve(TagDedupeDecision decision, String moreFields, int expectedStatus) {
        patch(decision, "{\"status\":\"APPROVED\"" + moreFields + "}", expectedStatus);
    }

    private void patch(TagDedupeDecision decision, String body, int expectedStatus) {
        io.restassured.RestAssured.given().contentType("application/json").body(body)
                .when().patch("/v1/tags/dedupe-decisions/" + decision.getId())
                .then().statusCode(expectedStatus);
    }
}
