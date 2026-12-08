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
package ws.furrify.storage.service.book.chapter.version;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.entity.dto.BaseEntityDTO;
import ws.furrify.core.exception.Errors;
import ws.furrify.core.exception.ReferenceNotFoundException;
import ws.furrify.core.service.BaseEntityCrudService;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.storage.domain.book.chapter.version.BookChapterVersion;
import ws.furrify.storage.domain.book.chapter.version.BookChapterVersionRepository;
import ws.furrify.storage.dto.book.chapter.BookChapterDTO;
import ws.furrify.storage.dto.book.chapter.version.BookChapterVersionDTO;
import ws.furrify.storage.dto.book.chapter.version.request.PatchBookChapterVersionRequest;
import ws.furrify.storage.service.book.chapter.BookChapterEntityService;
import ws.furrify.storage.service.media.MediaEntityService;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class BookChapterVersionEntityService extends BaseEntityCrudService<BookChapterVersion, BookChapterVersionDTO, PatchBookChapterVersionRequest> {

    private final BookChapterEntityService bookChapterEntityService;
    private final BookChapterVersionRepository bookChapterVersionRepository;
    private final AsyncUtils asyncUtils;
    private final MediaEntityService mediaEntityService;

    @Autowired
    public BookChapterVersionEntityService(BookChapterVersionRepository bookChapterVersionRepository,
                                           BaseDTOMapper<BookChapterVersion, BookChapterVersionDTO, PatchBookChapterVersionRequest> dtoMapper,
                                           @Lazy BookChapterEntityService bookChapterEntityService,
                                           AsyncUtils asyncUtils,
                                           MediaEntityService mediaEntityService) {
        super(bookChapterVersionRepository, dtoMapper);
        this.mediaEntityService = mediaEntityService;
        this.bookChapterVersionRepository = bookChapterVersionRepository;
        this.bookChapterEntityService = bookChapterEntityService;
        this.asyncUtils = asyncUtils;
    }

    @Override
    @Transactional
    public BookChapterVersionDTO create(BookChapterVersionDTO dto) {
        BookChapterVersionDTO createdDto = super.create(dto);
        if (createdDto.getChapter() != null && createdDto.getChapter().getId() != null) {
            Integer number = renumberChapters(Set.of(createdDto.getChapter().getId())).get(createdDto.getId());
            if (number != null) createdDto.setChapterVersion(number);
        }
        asyncUtils.runAsyncAfterCommitNoTransaction(() -> {
            if (createdDto.getChapter() != null && createdDto.getChapter().getId() != null) {
                this.bookChapterEntityService.updateChapterCurrentWordCountAsync(createdDto.getChapter().getId());
            }
        });
        return createdDto;
    }

    @Override
    @Transactional
    public BookChapterVersionDTO patchById(UUID id, PatchBookChapterVersionRequest patchDto) {

        boolean contentChanged = patchDto != null && (
                (patchDto.getContentHtml() != null && patchDto.getContentHtml().isPresent())
                        || (patchDto.getAuthorNotesStart() != null && patchDto.getAuthorNotesStart().isPresent())
                        || (patchDto.getAuthorNotesEnd() != null && patchDto.getAuthorNotesEnd().isPresent()));
        boolean chapterChanged = patchDto != null && patchDto.getChapter() != null && patchDto.getChapter().isPresent();
        UUID previousChapterId = chapterChanged
                ? this.findById(id).map(BookChapterVersionDTO::getChapter).map(BaseEntityDTO::getId).orElse(null)
                : null;
        boolean dateChanged = patchDto != null && patchDto.getContentUpdatedAt() != null && patchDto.getContentUpdatedAt().isPresent();
        BookChapterVersionDTO patchedDto = super.patchById(id, patchDto);
        UUID chapterId = patchedDto.getChapter() != null ? patchedDto.getChapter().getId() : null;

        // new content can move contentUpdatedAt (BookChapterVersionProcessorService), so can the date itself
        if ((contentChanged || dateChanged || chapterChanged) && chapterId != null) {
            Set<UUID> chapters = new HashSet<>();
            chapters.add(chapterId);
            if (previousChapterId != null) chapters.add(previousChapterId);
            Integer number = renumberChapters(chapters).get(id);
            if (number != null) patchedDto.setChapterVersion(number);
        }

        if (contentChanged || chapterChanged) {
            asyncUtils.runAsyncAfterCommitNoTransaction(() -> {
                if (chapterId != null) {
                    this.bookChapterEntityService.updateChapterCurrentWordCountAsync(chapterId);
                }
                if (previousChapterId != null && !previousChapterId.equals(chapterId)) {
                    this.bookChapterEntityService.updateChapterCurrentWordCountAsync(previousChapterId);
                }
            });
        }
        return patchedDto;
    }

    @Override
    @Transactional
    protected BookChapterVersionDTO handlePatch(UUID id, PatchBookChapterVersionRequest patchDto) {
        this.handleInternalReference(patchDto.getChapter(), bookChapterEntityService);
        this.handleCollectionInternalReferences(patchDto.getMedia(), mediaEntityService);

        // content and notes arrive sanitized (BookChapterVersionProcessorService)
        BookChapterVersionDTO result = super.handlePatch(id, patchDto);
        if (patchDto.getContentHtml() != null && patchDto.getContentHtml().isPresent()) {
            long wordCount = BookChapterVersionProcessorService.calculateWordCount(result.getContentHtml());
            result.setWordCount(wordCount);
            bookChapterVersionRepository.updateWordCount(id, wordCount);
        }

        return result;
    }

    /**
     * Save versions {@link BookChapterVersionProcessorService#createBulk} has prepared (sanitized, word counts):
     * resolves chapters and media, numbers the versions and stores them in one short transaction.
     */
    @Transactional
    public List<BookChapterVersionDTO> createPreparedBulk(List<BookChapterVersionDTO> dtos) {
        Map<UUID, BookChapterDTO> chapterMap = new HashMap<>();
        Map<UUID, Integer> highestVersionMap = new HashMap<>();

        for (BookChapterVersionDTO dto : dtos) {
            if (dto.getChapter() == null || dto.getChapter().getId() == null) {
                throw new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage("null"));
            }
            UUID chapterId = dto.getChapter().getId();

            if (!chapterMap.containsKey(chapterId)) {
                BookChapterDTO chapterDto = bookChapterEntityService.findById(chapterId)
                        .orElseThrow(() -> new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(chapterId)));
                chapterMap.put(chapterId, chapterDto);
            }
            dto.setChapter(chapterMap.get(chapterId));
            // saved through the base handleCreate (this class's would resolve them one by one), so references are resolved here
            this.handleInternalCollectionReferences(dto, BookChapterVersionDTO::getMedia, BookChapterVersionDTO::setMedia, mediaEntityService);
            if (dto.getMediaMissing() == null) dto.setMediaMissing(false);

            int nextVersion = highestVersionMap.computeIfAbsent(chapterId, this::getHighestChapterVersion) + 1;
            highestVersionMap.put(chapterId, nextVersion);
            dto.setChapterVersion(nextVersion);
        }

        List<BookChapterVersion> entities = dtos.stream()
                .map(super::handleCreate)
                .map(dtoMapper::toEntity)
                .toList();

        List<BookChapterVersionDTO> created = entityRepository.saveAll(entities).stream()
                .map(dtoMapper::toDto)
                .toList();

        // a historic version may be older than the ones already there: number the chapters by date again
        Map<UUID, Integer> numbers = renumberChapters(chapterMap.keySet());
        created.forEach(version -> {
            Integer number = numbers.get(version.getId());
            if (number != null) version.setChapterVersion(number);
        });
        return created;
    }

    @Override
    @Transactional
    public List<BookChapterVersionDTO> patchBulk(Map<UUID, PatchBookChapterVersionRequest> patchDtos) {
        List<BookChapterVersionDTO> patchedDtos = super.patchBulk(patchDtos);

        Set<UUID> affectedChapterIds = patchedDtos.stream()
                .filter(dto -> dto.getChapter() != null && dto.getChapter().getId() != null)
                .map(dto -> dto.getChapter().getId())
                .collect(Collectors.toSet());

        Map<UUID, Integer> numbers = renumberChapters(affectedChapterIds);
        patchedDtos.forEach(version -> {
            Integer number = numbers.get(version.getId());
            if (number != null) version.setChapterVersion(number);
        });

        affectedChapterIds.forEach(chapterId ->
                asyncUtils.runAsyncAfterCommitNoTransaction(() ->
                        this.bookChapterEntityService.updateChapterCurrentWordCountAsync(chapterId)
                )
        );

        return patchedDtos;
    }

    @Override
    @Transactional
    protected BookChapterVersionDTO handleCreate(BookChapterVersionDTO dto) {
        this.handleInternalReference(dto, BookChapterVersionDTO::getChapter, BookChapterVersionDTO::setChapter, this.bookChapterEntityService);
        this.handleInternalCollectionReferences(dto, BookChapterVersionDTO::getMedia, BookChapterVersionDTO::setMedia, mediaEntityService);
        if (dto.getMediaMissing() == null) dto.setMediaMissing(false);

        if (dto.getChapterVersion() == null) {
            int highestVersion = this.getHighestChapterVersion(dto.getChapter().getId());
            dto.setChapterVersion(highestVersion + 1);
        }

        // content, notes, word count and contentUpdatedAt are prepared by BookChapterVersionProcessorService
        return super.handleCreate(dto);
    }

    @Override
    @Transactional
    protected Optional<BookChapterVersionDTO> handleDelete(UUID id) {
        BookChapterVersionDTO version = this.findById(id).orElseThrow(() -> new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(id)));
        UUID chapterId = version.getChapter().getId();

        Optional<BookChapterVersionDTO> result = super.handleDelete(id);
        renumberChapters(Set.of(chapterId)); // no gap where it was

        asyncUtils.runAsyncAfterCommitNoTransaction(() -> this.bookChapterEntityService.updateChapterCurrentWordCountAsync(chapterId));

        return result;
    }

    /** Chapters per renumbering statement (keeps the IN list a sane size for big imports). */
    private static final int RENUMBER_CHUNK = 500;

    /**
     * Number these chapters' versions 1, 2, ... by content date (oldest first; creation and id break ties),
     * whatever order they were imported in. Per 500 chapters: one SELECT of ids and current numbers in that
     * order (no content), the numbering in Java, one bulk UPDATE of only the versions whose number changed.
     * Returns version id → number. Pending inserts and deletes are flushed before the SELECT (Hibernate's
     * auto flush), so changes made in this transaction are included.
     */
    @Transactional
    public Map<UUID, Integer> renumberChapters(Collection<UUID> chapterIds) {
        Map<UUID, Integer> numbers = new HashMap<>();
        List<UUID> ids = chapterIds.stream().filter(Objects::nonNull).distinct().toList();
        for (int i = 0; i < ids.size(); i += RENUMBER_CHUNK) {
            List<UUID> chunk = ids.subList(i, Math.min(i + RENUMBER_CHUNK, ids.size()));
            Map<UUID, Integer> changed = new HashMap<>();
            UUID chapter = null;
            int number = 0;
            for (BookChapterVersionRepository.VersionNumber version : bookChapterVersionRepository.findVersionsInContentOrder(chunk)) {
                if (!version.getChapterId().equals(chapter)) {
                    chapter = version.getChapterId();
                    number = 0;
                }
                number++;
                numbers.put(version.getId(), number);
                if (!Integer.valueOf(number).equals(version.getChapterVersion())) {
                    changed.put(version.getId(), number);
                }
            }
            bookChapterVersionRepository.updateChapterVersions(changed);
        }
        return numbers;
    }

    @Transactional
    public int getHighestChapterVersion(UUID chapterId) {
        if (chapterId == null) {
            return 0;
        }
        return bookChapterVersionRepository.findHighestChapterVersionByChapterId(chapterId);
    }
}
