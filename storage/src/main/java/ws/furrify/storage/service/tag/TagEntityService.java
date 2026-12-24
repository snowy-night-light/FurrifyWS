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

import ws.furrify.storage.domain.book.Book;
import ws.furrify.storage.domain.tag.implication.TagImplicationRepository;
import ws.furrify.storage.service.book.BookImpliedTagService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import ws.furrify.core.entity.BaseEntityRepository;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.service.BaseEntityCrudService;
import ws.furrify.storage.domain.tag.Tag;
import ws.furrify.storage.dto.tag.TagDTO;
import ws.furrify.storage.dto.tag.request.PatchTagRequest;
import ws.furrify.storage.service.library.LibraryEntityService;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.core.utils.TagNameNormalizer;
import ws.furrify.storage.domain.book.BookRepository;
import ws.furrify.storage.service.book.BookDescriptionTagService;
import ws.furrify.storage.shared.exception.StorageErrors;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class TagEntityService extends BaseEntityCrudService<Tag, TagDTO, PatchTagRequest> {

    private final TagCategoryEntityService tagCategoryEntityService;
    private final LibraryEntityService libraryEntityService;
    private final BookRepository bookRepository;
    private final BookDescriptionTagService bookDescriptionTagService;
    private final AsyncUtils asyncUtils;
    private final TagImplicationRepository tagImplicationRepository;
    private final BookImpliedTagService bookImpliedTagService;

    @Autowired
    public TagEntityService(BaseEntityRepository<Tag> entityRepository, BaseDTOMapper<Tag, TagDTO, PatchTagRequest> dtoMapper, TagCategoryEntityService tagCategoryEntityService, LibraryEntityService libraryEntityService,
                            BookRepository bookRepository, @Lazy BookDescriptionTagService bookDescriptionTagService, AsyncUtils asyncUtils,
                            TagImplicationRepository tagImplicationRepository, @Lazy BookImpliedTagService bookImpliedTagService) {
        super(entityRepository, dtoMapper);
        this.tagCategoryEntityService = tagCategoryEntityService;
        this.libraryEntityService = libraryEntityService;
        this.bookRepository = bookRepository;
        this.bookDescriptionTagService = bookDescriptionTagService;
        this.asyncUtils = asyncUtils;
        this.tagImplicationRepository = tagImplicationRepository;
        this.bookImpliedTagService = bookImpliedTagService;
    }

    @Override
    @Transactional
    public TagDTO create(TagDTO dto) {
        TagDTO created = super.create(dto);
        replaceCandidatesWithTagsAfterCommit(List.of(created));
        return created;
    }

    @Override
    @Transactional
    public List<TagDTO> createBulk(List<TagDTO> dtos) {
        List<TagDTO> created = super.createBulk(dtos);
        replaceCandidatesWithTagsAfterCommit(created);
        return created;
    }

    private void replaceCandidatesWithTagsAfterCommit(List<TagDTO> tags) {
        List<TagDTO> named = List.copyOf(tags);
        asyncUtils.runAsyncAfterCommitNoTransaction(() -> named.forEach(tag ->
                bookDescriptionTagService.replaceCandidateWithTags(tag.getOwnerId(), TagNameNormalizer.normalize(tag.getName()), List.of(tag.getId()))));
    }

    /** Removes this tag from books and implications, then recomputes implied tags for affected books after commit. */
    @Override
    @Transactional
    protected Optional<TagDTO> handleDelete(UUID id) {
        bookRepository.findLinkedToDescriptionTags(List.of(id))
                .forEach(book -> book.getDescriptionTags().removeIf(tag -> tag.getId().equals(id)));

        List<Book> implying = bookRepository.findLinkedToImpliedTags(List.of(id));
        implying.forEach(book -> book.getImpliedTags().removeIf(tag -> tag.getId().equals(id)));

        bookRepository.flush();

        tagImplicationRepository.deleteByTags(List.of(id));

        List<UUID> bookIds = implying.stream().map(Book::getId).toList();

        asyncUtils.runAsyncAfterCommitNoTransaction(() -> bookImpliedTagService.refreshImpliedTagsOfBooks(bookIds));

        return super.handleDelete(id);
    }

    @Override
    protected TagDTO handleCreate(TagDTO dto) {
        if (dto.getLibrary() == null || dto.getLibrary().getId() == null) {
            throw new ServiceLogicException(StorageErrors.GLOBAL_TAGS_DISABLED.getErrorMessage());
        }
        super.handleInternalReference(dto, TagDTO::getCategory, TagDTO::setCategory, tagCategoryEntityService);
        super.handleInternalReference(dto, TagDTO::getLibrary, TagDTO::setLibrary, libraryEntityService);

        super.handleUniqueConstraint(dto, Map.of(
                "name", TagDTO::getName
        ));

        return super.handleCreate(dto);
    }

    @Override
    protected TagDTO handlePatch(UUID id, PatchTagRequest patchDto) {
        if (patchDto.getLibrary().isPresent() && patchDto.getLibrary().get() == null) {
            throw new ServiceLogicException(StorageErrors.GLOBAL_TAGS_DISABLED.getErrorMessage());
        }
        super.handleInternalReference(patchDto.getCategory(), tagCategoryEntityService);
        super.handleInternalReference(patchDto.getLibrary(), libraryEntityService);

        super.handleUniqueConstraint(id, patchDto, Map.of(
                "name", PatchTagRequest::getName
        ));

        return super.handlePatch(id, patchDto);
    }
}
