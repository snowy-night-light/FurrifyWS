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
package ws.furrify.storage.service.book;

import lombok.extern.slf4j.Slf4j;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.exception.Errors;
import ws.furrify.core.exception.ReferenceNotFoundException;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.service.BaseEntityCrudService;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.core.utils.DescriptionHashUtils;
import ws.furrify.core.utils.TagNameNormalizer;
import ws.furrify.openapi.gen.attachment.api.AttachmentFileV1RestControllerApiClient;
import ws.furrify.storage.domain.book.Book;
import ws.furrify.storage.domain.book.BookRepository;
import ws.furrify.storage.domain.book.chapter.BookChapterRepository;
import ws.furrify.storage.domain.library.Library;
import ws.furrify.storage.domain.tag.Tag;
import ws.furrify.storage.domain.tag.TagRepository;
import ws.furrify.storage.domain.tag.alias.TagAlias;
import ws.furrify.storage.domain.tag.alias.TagAliasRepository;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecision;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecisionRepository;
import ws.furrify.storage.dto.book.BookDTO;
import ws.furrify.storage.dto.book.request.DescriptionTagCandidateRequest;
import ws.furrify.storage.dto.book.request.PatchBookRequest;
import ws.furrify.storage.dto.library.LibraryDTO;
import ws.furrify.storage.service.artist.ArtistEntityService;
import ws.furrify.storage.service.library.LibraryEntityService;
import ws.furrify.storage.service.media.MediaEntityService;
import ws.furrify.storage.service.source.SourceEntityService;
import ws.furrify.storage.service.tag.TagEntityService;
import ws.furrify.storage.shared.exception.StorageErrors;
import ws.furrify.storage.shared.util.ContentHtmlSanitizerUtil;

import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Service
@Slf4j
public class BookEntityService extends BaseEntityCrudService<Book, BookDTO, PatchBookRequest> {

    /** Chunk size for tag and alias lookup queries. */
    private static final int DESCRIPTION_TAG_LOOKUP_CHUNK = 500;

    private final MediaEntityService mediaEntityService;
    private final BookChapterRepository bookChapterRepository;
    private final BookRepository bookRepository;
    private final TagEntityService tagEntityService;
    private final ArtistEntityService artistEntityService;
    private final LibraryEntityService libraryEntityService;
    private final SourceEntityService sourceEntityService;
    private final BookFileGenerationService bookFileGenerationService;
    private final BookDescriptionTagService bookDescriptionTagService;
    private final TagRepository tagRepository;
    private final TagAliasRepository tagAliasRepository;
    private final TagDedupeDecisionRepository tagDedupeDecisionRepository;
    private final AttachmentFileV1RestControllerApiClient attachmentFileV1RestControllerApiClient;
    private final AsyncUtils asyncUtils;
    private final BookImpliedTagService bookImpliedTagService;

    private final Map<UUID, ScheduledFuture<?>> pendingWordCountTasks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> firstScheduledTimes = new ConcurrentHashMap<>();

    @Autowired
    public BookEntityService(BookRepository bookRepository, BaseDTOMapper<Book, BookDTO, PatchBookRequest> dtoMapper, MediaEntityService mediaEntityService, BookChapterRepository bookChapterRepository, TagEntityService tagEntityService, ArtistEntityService artistEntityService, LibraryEntityService libraryEntityService, SourceEntityService sourceEntityService, @Lazy BookFileGenerationService bookFileGenerationService, @Lazy BookDescriptionTagService bookDescriptionTagService, TagRepository tagRepository, TagAliasRepository tagAliasRepository, TagDedupeDecisionRepository tagDedupeDecisionRepository, AttachmentFileV1RestControllerApiClient attachmentFileV1RestControllerApiClient, AsyncUtils asyncUtils, BookImpliedTagService bookImpliedTagService) {
        super(bookRepository, dtoMapper);
        this.bookRepository = bookRepository;
        this.bookChapterRepository = bookChapterRepository;
        this.mediaEntityService = mediaEntityService;
        this.tagEntityService = tagEntityService;
        this.artistEntityService = artistEntityService;
        this.libraryEntityService = libraryEntityService;
        this.sourceEntityService = sourceEntityService;
        this.bookFileGenerationService = bookFileGenerationService;
        this.bookDescriptionTagService = bookDescriptionTagService;
        this.tagRepository = tagRepository;
        this.tagAliasRepository = tagAliasRepository;
        this.tagDedupeDecisionRepository = tagDedupeDecisionRepository;
        this.attachmentFileV1RestControllerApiClient = attachmentFileV1RestControllerApiClient;
        this.asyncUtils = asyncUtils;
        this.bookImpliedTagService = bookImpliedTagService;
    }

    @Override
    @Transactional
    public BookDTO create(BookDTO dto) {
        BookDTO created = super.create(dto);
        refreshImpliedTagsAfterCommit(List.of(created.getId()));
        return created;
    }

    @Override
    @Transactional
    public List<BookDTO> createBulk(List<BookDTO> dtos) {
        List<BookDTO> created = super.createBulk(dtos);
        refreshImpliedTagsAfterCommit(created.stream().map(BookDTO::getId).toList());
        return created;
    }

    private void refreshImpliedTagsAfterCommit(List<UUID> bookIds) {
        List<UUID> ids = List.copyOf(bookIds);
        asyncUtils.runAsyncAfterCommitNoTransaction(() -> bookImpliedTagService.refreshImpliedTagsOfBooks(ids));
    }

    @Override
    @Transactional
    protected BookDTO handleCreate(BookDTO dto) {
        this.handleInternalReference(dto, BookDTO::getCover, BookDTO::setCover, mediaEntityService);
        this.handleInternalReference(dto, BookDTO::getLibrary, BookDTO::setLibrary, libraryEntityService);
        if (dto.getSequels() != null) {
            dto.getSequels().forEach(seqId -> {
                if (!this.existsById(seqId)) throw new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(seqId));
            });
        }
        if (dto.getPrequels() != null) {
            dto.getPrequels().forEach(preId -> {
                if (!this.existsById(preId)) throw new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(preId));
            });
        }
        this.handleInternalCollectionReferences(dto, BookDTO::getTags, BookDTO::setTags, tagEntityService);
        this.handleInternalCollectionReferences(dto, BookDTO::getArtists, BookDTO::setArtists, artistEntityService);
        this.handleInternalCollectionReferences(dto, BookDTO::getSources, BookDTO::setSources, sourceEntityService);

        // Later calculated
        dto.setTotalWordCount(0L);

        // Sanitize html
        dto.setDescriptionHtml(sanitizeHtml(dto.getDescriptionHtml()));
        dto.setShortDescriptionHtml(sanitizeHtml(dto.getShortDescriptionHtml()));

        dto.setNeedsBookFileGeneration(true);

        // Verify user can update likes and dislikes based on library setting
        LibraryDTO libraryDTO = dto.getLibrary();
        checkLikesEnabled(libraryDTO, dto.getLikes(), dto.getDislikes());

        return super.handleCreate(dto);
    }

    @Override
    @Transactional
    protected BookDTO handlePatch(UUID id, PatchBookRequest patchDto) {
        this.handleInternalReference(patchDto.getCover(), mediaEntityService);
        if (patchDto.getSequels() != null && patchDto.getSequels().isPresent() && patchDto.getSequels().get() != null) {
            patchDto.getSequels().get().forEach(req -> {
                if (req != null && !this.existsById(req.getId())) {
                    throw new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(req.getId()));
                }
            });
        }
        if (patchDto.getPrequels() != null && patchDto.getPrequels().isPresent() && patchDto.getPrequels().get() != null) {
            patchDto.getPrequels().get().forEach(req -> {
                if (req != null && !this.existsById(req.getId())) {
                    throw new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(req.getId()));
                }
            });
        }
        this.handleInternalReference(patchDto.getLibrary(), libraryEntityService);
        this.handleCollectionInternalReferences(patchDto.getTags(), tagEntityService);
        this.handleCollectionInternalReferences(patchDto.getArtists(), artistEntityService);
        this.handleCollectionInternalReferences(patchDto.getSources(), sourceEntityService);

        // Sanitize html
        if (patchDto.getDescriptionHtml().isPresent()) {
            patchDto.setDescriptionHtml(JsonNullable.of(sanitizeHtml(patchDto.getDescriptionHtml().get())));
        }
        if (patchDto.getShortDescriptionHtml().isPresent()) {
            patchDto.setShortDescriptionHtml(JsonNullable.of(sanitizeHtml(patchDto.getShortDescriptionHtml().get())));
        }

        // Verify user can update likes and dislikes based on library setting (only load the book
        // when the patch actually touches them; checkLikesEnabled is a no-op otherwise)
        if (patchDto.getLikes().isPresent() || patchDto.getDislikes().isPresent()) {
            LibraryDTO libraryDTO = super.findById(id).orElseThrow(() -> new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(id))).getLibrary();
            checkLikesEnabled(libraryDTO, patchDto.getLikes().orElse(null), patchDto.getDislikes().orElse(null));
        }

        boolean needsRegeneration = patchDto.getTitle().isPresent() ||
                patchDto.getDescriptionHtml().isPresent() ||
                patchDto.getShortDescriptionHtml().isPresent() ||
                patchDto.getArtists().isPresent() ||
                patchDto.getTags().isPresent() ||
                patchDto.getCover().isPresent();

        // Re-extract only when the description content actually changed.
        boolean descriptionChanged = (patchDto.getDescriptionHtml().isPresent() || patchDto.getShortDescriptionHtml().isPresent())
                && updateDescriptionHashIfChanged(id, patchDto);

        BookDTO patchedBook = super.handlePatch(id, patchDto);

        if (needsRegeneration) {
            asyncUtils.runAsyncAfterCommitNoTransaction(() -> bookFileGenerationService.executeScheduleGeneration(id));
        }
        if (descriptionChanged) {
            asyncUtils.runAsyncAfterCommitNoTransaction(() -> bookDescriptionTagService.requestExtraction(id));
        }
        if (patchDto.getTags().isPresent()) {
            refreshImpliedTagsAfterCommit(List.of(id));
        }

        return patchedBook;
    }

    @Override
    @Transactional
    protected Optional<BookDTO> handleDelete(UUID id) {
        // Book files are deleted after commit by BookEntityListener (also on library deletion).
        // The cover is not deleted here: unused media are removed by MediaOrphanCleanupService.
        return super.handleDelete(id);
    }

    private boolean updateDescriptionHashIfChanged(UUID id, PatchBookRequest patchDto) {
        BookRepository.BookDescriptionStateProjection state = bookRepository.findDescriptionState(id).orElse(null);
        if (state == null) {
            return false; // handlePatch reports the missing book
        }
        String description = patchDto.getDescriptionHtml().isPresent() ? patchDto.getDescriptionHtml().get() : state.getDescriptionHtml();
        String shortDescription = patchDto.getShortDescriptionHtml().isPresent() ? patchDto.getShortDescriptionHtml().get() : state.getShortDescriptionHtml();
        String hash = DescriptionHashUtils.hash(description, shortDescription);
        if (hash.equals(state.getDescriptionHash())) {
            return false;
        }
        bookRepository.updateDescriptionHash(id, hash);
        return true;
    }

    private String sanitizeHtml(String html) {
        return ContentHtmlSanitizerUtil.sanitize(html);
    }

    private void checkLikesEnabled(LibraryDTO libraryDTO, Integer likes, Integer dislikes) {
        if (dislikes != null && !libraryDTO.getDislikesEnabled()) {
            throw new ServiceLogicException(StorageErrors.DISLIKES_DISABLED_EXCEPTION.getErrorMessage(libraryDTO.getId()));
        }

        if (likes != null && !libraryDTO.getLikesEnabled()) {
            throw new ServiceLogicException(StorageErrors.LIKES_DISABLED_EXCEPTION.getErrorMessage(libraryDTO.getId()));
        }
    }

    @Transactional
    public void updateBookTotalWordCount(UUID bookId) {
        if (bookId == null) {
            return;
        }

        long bookWordCount = bookChapterRepository.sumWordsByBookId(bookId);
        bookRepository.updateTotalWordCountAndMarkNeedsGeneration(bookId, bookWordCount);
        bookRepository.refreshChaptersCount(bookId);

        asyncUtils.runAsyncAfterCommitNoTransaction(() -> this.bookFileGenerationService.executeScheduleGeneration(bookId));
    }

    public void updateBookTotalWordCountAsync(UUID bookId) {
        if (bookId == null) {
            return;
        }

        long now = System.currentTimeMillis();
        Long firstTime = firstScheduledTimes.putIfAbsent(bookId, now);
        if (firstTime == null) {
            firstTime = now;
        }

        ScheduledFuture<?> existing = pendingWordCountTasks.get(bookId);
        if (existing != null && (now - firstTime < 5000)) {
            existing.cancel(false);
        } else if (existing != null && !existing.isDone()) {
            return;
        }

        ScheduledFuture<?> newTask = asyncUtils.runAsyncLaterNoTransaction(() -> {
            try {
                pendingWordCountTasks.remove(bookId);
                firstScheduledTimes.remove(bookId);
                asyncUtils.runInTransaction(() -> this.updateBookTotalWordCount(bookId));
            } catch (Exception e) {
                log.error("Failed to execute debounced total word count update for bookId: {}", bookId, e);
            }
        }, java.time.Duration.ofSeconds(1));

        pendingWordCountTasks.put(bookId, newTask);
    }

    /** Up to {@code limit} books waiting for their files to be generated (not given up on). */
    @Transactional(readOnly = true)
    public List<UUID> findBookIdsNeedingGeneration(int limit) {
        return bookRepository.findBookIdsNeedingGeneration(PageRequest.of(0, limit));
    }

    /** Up to {@code limit} books with a worker task generating their files. */
    @Transactional(readOnly = true)
    public List<BookRepository.BookActiveTaskProjection> findBooksWithActiveWorkerTask(int limit) {
        return bookRepository.findBooksWithActiveWorkerTask(PageRequest.of(0, limit));
    }

    @Transactional
    public void markNeedsGeneration(UUID bookId, boolean needsGeneration) {
        if (bookId != null) {
            bookRepository.updateNeedsBookFileGeneration(bookId, needsGeneration);
        }
    }

    @Transactional
    public BookDTO claimBookForGeneration(UUID bookId) {
        if (bookId == null) {
            return null;
        }
        int updated = bookRepository.claimBookForGeneration(bookId);
        if (updated > 0) {
            return this.findById(bookId).orElse(null);
        }
        return null;
    }

    @Transactional
    public void updateBookFileWorkerTaskInfo(UUID bookId, Map<String, UUID> newFormatReferenceIds, UUID newActiveWorkerTaskId) {
        BookDTO book = this.internalFindById(bookId).orElse(null);
        if (book != null) {
            if (newFormatReferenceIds != null) {
                if (book.getFormatReferenceIds() != null) {
                    // replaced (or dropped) files are deleted once this is committed
                    Set<UUID> oldAttachments = new HashSet<>(book.getFormatReferenceIds().values());
                    oldAttachments.removeAll(new HashSet<>(newFormatReferenceIds.values()));
                    oldAttachments.remove(null);
                    deleteAttachmentFilesAsync(bookId, oldAttachments);
                    book.getFormatReferenceIds().clear();
                    book.getFormatReferenceIds().putAll(newFormatReferenceIds);
                } else {
                    book.setFormatReferenceIds(newFormatReferenceIds);
                }
            }
            book.setActiveWorkerTaskId(newActiveWorkerTaskId);
            book.setGenerationRetryCount(0);
            book.setFileGenerationFailed(false);
            this.internalPutById(bookId, book);
        }
    }

    @Transactional
    public void assignWorkerTask(UUID bookId, UUID workerTaskId) {
        BookDTO book = this.internalFindById(bookId).orElse(null);
        if (book != null) {
            book.setActiveWorkerTaskId(workerTaskId);
            // The current files stay until the worker delivers the new ones: updateBookFileWorkerTaskInfo
            // then deletes the ones that were replaced. Readers keep a file meanwhile, and a failed
            // generation leaves the book with its old files instead of none.
            book.setNeedsBookFileGeneration(false);
            this.internalPutById(bookId, book);
        }
    }

    @Transactional
    public void clearActiveWorkerTaskId(UUID bookId) {
        if (bookId != null) {
            bookRepository.clearActiveWorkerTaskId(bookId);
        }
    }

    @Transactional
    public void incrementGenerationRetryCount(UUID bookId) {
        if (bookId != null) {
            bookRepository.incrementGenerationRetryCount(bookId);
        }
    }

    @Transactional
    public void resetGenerationRetryCount(UUID bookId) {
        if (bookId != null) {
            bookRepository.resetGenerationRetryCount(bookId);
        }
    }

    @Transactional
    public void markFileGenerationFailed(UUID bookId) {
        if (bookId != null) {
            bookRepository.markFileGenerationFailed(bookId);
        }
    }

    @Transactional
    public boolean tryMarkNeedsDescriptionTagsIfIdle(UUID bookId) {
        return bookId != null && bookRepository.markNeedsDescriptionTagsIfIdle(bookId) > 0;
    }

    @Transactional
    public void markNeedsDescriptionTagsKeepingRetries(UUID bookId) {
        if (bookId != null) {
            bookRepository.markNeedsDescriptionTagsKeepingRetries(bookId);
        }
    }

    @Transactional
    public UUID claimBookForDescriptionTagsAndGetOwner(UUID bookId) {
        if (bookId == null || bookRepository.claimBookForDescriptionTags(bookId) == 0) {
            return null;
        }
        return bookRepository.findOwnerId(bookId).orElse(null);
    }

    @Transactional
    public void assignDescriptionTagTask(UUID bookId, UUID taskId) {
        bookRepository.assignDescriptionTagTask(bookId, taskId);
    }

    @Transactional
    public void clearDescriptionTagTask(UUID bookId, UUID taskId) {
        bookRepository.clearDescriptionTagTask(bookId, taskId);
    }

    @Transactional
    public void incrementDescriptionTagRetryCount(UUID bookId) {
        bookRepository.incrementDescriptionTagRetryCount(bookId);
    }

    @Transactional
    public void markDescriptionTagExtractionFailed(UUID bookId) {
        bookRepository.markDescriptionTagExtractionFailed(bookId);
    }

    @Transactional(readOnly = true)
    public List<UUID> findBookIdsNeedingDescriptionTags(int limit) {
        return bookRepository.findBookIdsNeedingDescriptionTags(PageRequest.of(0, limit));
    }

    @Transactional(readOnly = true)
    public List<BookRepository.BookDescriptionTagTaskProjection> findBooksWithActiveDescriptionTagTask(int limit) {
        return bookRepository.findBooksWithActiveDescriptionTagTask(PageRequest.of(0, limit));
    }

    /**
     * Replaces a book's description tags and unmatched candidates from a worker result.
     * Returns {@code false} if {@code taskId} is no longer active; requeues if the description changed mid-run.
     */
    @Transactional
    public boolean applyDescriptionTags(UUID bookId, UUID taskId, String processedDescriptionHash, List<DescriptionTagCandidateRequest> candidates) {
        BookRepository.BookDescriptionStateProjection descriptionState = bookRepository.findDescriptionState(bookId)
                .orElseThrow(() -> new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(bookId)));
        // Atomically clear activeDescriptionTagTaskId only if it still equals taskId so a stale or superseded task cannot overwrite results.
        if (taskId == null || !taskId.equals(descriptionState.getActiveDescriptionTagTaskId())
                || bookRepository.finishDescriptionTagTask(bookId, taskId, ZonedDateTime.now()) == 0) {
            log.debug("Description tags of task {} for book {} ignored: it is not the book's active task", taskId, bookId);
            return false;
        }
        // Re-queue if the description changed after the worker read it (keeping retry count since this task succeeded).
        if (!Objects.equals(processedDescriptionHash, descriptionState.getDescriptionHash())) {
            log.debug("Description of book {} changed while task {} read it: reading it again", bookId, taskId);
            bookRepository.markNeedsDescriptionTagsKeepingRetries(bookId);
        }

        Book book = bookRepository.findById(bookId)
                .orElseThrow(() -> new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(bookId)));

        // Deduplicate by normalized name; keep a candidate when unmatched if any strategy marked it keepIfUnmatched.
        Map<String, Boolean> keepIfUnmatchedByCandidateName = new LinkedHashMap<>();
        if (candidates != null) {
            for (DescriptionTagCandidateRequest candidate : candidates) {
                String normalizedName = candidate != null ? TagNameNormalizer.normalize(candidate.getName()) : null;
                if (normalizedName != null) {
                    keepIfUnmatchedByCandidateName.merge(normalizedName, Boolean.TRUE.equals(candidate.getKeepIfUnmatched()), Boolean::logicalOr);
                }
            }
        }

        // First lookup batch: resolve exact candidate names against existing tags and aliases.
        Map<String, Tag> matchedTagsByNormalizedName = new HashMap<>(matchDescriptionTags(book, keepIfUnmatchedByCandidateName.keySet()));
        List<String> unmatchedCandidateNames = keepIfUnmatchedByCandidateName.keySet().stream()
                .filter(candidateName -> !matchedTagsByNormalizedName.containsKey(candidateName))
                .toList();

        // Second lookup batch: gather word subphrases of unmatched candidates, slash sides of all candidates
        // (even matched slash tags so known sides are also added), and targets from prior applied dedupe splits.
        Set<String> extraLookupNames = new HashSet<>();

        unmatchedCandidateNames.forEach(candidateName -> extraLookupNames.addAll(DescriptionTagSplitter.candidateWordPhrases(candidateName)));
        keepIfUnmatchedByCandidateName.keySet().forEach(candidateName -> extraLookupNames.addAll(DescriptionTagSplitter.candidateSlashParts(candidateName)));

        Map<String, List<String>> previouslyDecidedSplitsByCandidate = findDecidedSplits(book, unmatchedCandidateNames);
        previouslyDecidedSplitsByCandidate.values().forEach(extraLookupNames::addAll);

        extraLookupNames.removeAll(matchedTagsByNormalizedName.keySet());

        matchedTagsByNormalizedName.putAll(matchDescriptionTags(book, extraLookupNames));

        // Direct book tags take precedence; avoid duplicating them inside descriptionTags.
        Set<UUID> existingBookTagIds = new HashSet<>();
        if (book.getTags() != null) {
            book.getTags().forEach(tag -> existingBookTagIds.add(tag.getId()));
        }
        Map<UUID, Tag> resolvedDescriptionTagsById = new LinkedHashMap<>();
        Set<String> unmatchedCandidateLeftovers = new LinkedHashSet<>();
        Consumer<Tag> addDescriptionTagIfNotAlreadyOnBook = tag -> {
            if (!existingBookTagIds.contains(tag.getId())) {
                resolvedDescriptionTagsById.putIfAbsent(tag.getId(), tag);
            }
        };

        keepIfUnmatchedByCandidateName.forEach((candidateName, keepIfUnmatched) -> {
            // Run before the exact-match return so a slash tag like "urban/fantasy" also attaches known individual sides.
            DescriptionTagSplitter.findKnownSlashParts(candidateName, matchedTagsByNormalizedName.keySet())
                    .forEach(slashPart -> addDescriptionTagIfNotAlreadyOnBook.accept(matchedTagsByNormalizedName.get(slashPart)));
            Tag exactMatchTag = matchedTagsByNormalizedName.get(candidateName);
            if (exactMatchTag != null) {
                addDescriptionTagIfNotAlreadyOnBook.accept(exactMatchTag);
                return;
            }
            // Prefer prior applied dedupe split decisions (e.g. "mystery thriller" -> ["mystery", "thriller"]) over heuristic word-splitting.
            List<Tag> decidedSplitTags = previouslyDecidedSplitsByCandidate.getOrDefault(candidateName, List.of()).stream()
                    .map(matchedTagsByNormalizedName::get)
                    .filter(Objects::nonNull)
                    .toList();
            if (!decidedSplitTags.isEmpty()) {
                decidedSplitTags.forEach(addDescriptionTagIfNotAlreadyOnBook);
                return;
            }
            // Fall back to greedy longest-phrase splitting; persist unmatched gaps only for high-confidence candidates.
            DescriptionTagSplitter.SplitResult phraseSplitResult = DescriptionTagSplitter.splitByKnownTags(candidateName, matchedTagsByNormalizedName.keySet());
            phraseSplitResult.matchedTagNames()
                    .forEach(matchedPhrase -> addDescriptionTagIfNotAlreadyOnBook.accept(matchedTagsByNormalizedName.get(matchedPhrase)));
            if (keepIfUnmatched) {
                unmatchedCandidateLeftovers.addAll(phraseSplitResult.unmatchedLeftovers());
            }
        });

        replaceInPlace(book.getDescriptionTags(), new ArrayList<>(resolvedDescriptionTagsById.values()), book::setDescriptionTags);
        replaceInPlace(book.getDescriptionTagCandidates(), new ArrayList<>(unmatchedCandidateLeftovers), book::setDescriptionTagCandidates);
        bookImpliedTagService.refreshImpliedTags(book);
        bookRepository.save(book);
        return true;
    }

    /** Returns decided tag splits for this library keyed by candidate name. */
    private Map<String, List<String>> findDecidedSplits(Book book, List<String> names) {
        if (book.getLibrary() == null || names.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> splits = new HashMap<>();
        for (TagDedupeDecision decision : tagDedupeDecisionRepository.findAppliedImplies(book.getLibrary().getId(), names)) {
            if (decision.getOtherTagNames() != null && !decision.getOtherTagNames().isEmpty()) {
                List<String> tagNames = new ArrayList<>(decision.getOtherTagNames());
                tagNames.addFirst(TagNameNormalizer.normalize(decision.getTagName()));
                splits.put(decision.getCandidateName(), tagNames);
            }
        }
        return splits;
    }

    // Mutate managed collections in place so Hibernate tracks the changes.
    private static <T> void replaceInPlace(List<T> current, List<T> values, java.util.function.Consumer<List<T>> setter) {
        if (current == null) {
            setter.accept(values);
        } else {
            current.clear();
            current.addAll(values);
        }
    }

    /** Matches normalized names to tags: exact tag name beats alias, and the book's library beats global tags. */
    private Map<String, Tag> matchDescriptionTags(Book book, Collection<String> normalizedNames) {
        Map<String, Tag> matchedTagsByName = new HashMap<>();
        if (normalizedNames.isEmpty()) {
            return matchedTagsByName;
        }
        UUID ownerId = book.getOwnerId();
        UUID bookLibraryId = book.getLibrary() != null ? book.getLibrary().getId() : null;
        List<String> allNormalizedNames = List.copyOf(normalizedNames);

        // Query in chunks to keep SQL IN-clause parameter lists bounded.
        for (int chunkStartIndex = 0; chunkStartIndex < allNormalizedNames.size(); chunkStartIndex += DESCRIPTION_TAG_LOOKUP_CHUNK) {
            List<String> nameChunk = allNormalizedNames.subList(chunkStartIndex, Math.min(chunkStartIndex + DESCRIPTION_TAG_LOOKUP_CHUNK, allNormalizedNames.size()));

            // The repository returns all of the owner's tags/aliases across libraries; merge picks the highest-priority
            // scope (book's library > global > other library) so an unrelated library's tag cannot shadow a usable one.
            Map<String, Tag> bestTagByAlias = new HashMap<>();
            for (TagAlias alias : tagAliasRepository.findByOwnerAndNormalizedAliases(ownerId, nameChunk)) {
                bestTagByAlias.merge(alias.getNormalizedAlias(), alias.getTargetTag(),
                        (currentBest, candidateTag) -> preferHigherPriorityTag(currentBest, candidateTag, bookLibraryId));
            }
            Map<String, Tag> bestTagByExactName = new HashMap<>();
            for (Tag tag : tagRepository.findByOwnerAndNormalizedNames(ownerId, nameChunk)) {
                bestTagByExactName.merge(tag.getNormalizedName(), tag,
                        (currentBest, candidateTag) -> preferHigherPriorityTag(currentBest, candidateTag, bookLibraryId));
            }

            for (String normalizedName : nameChunk) {
                // Exact tag name wins over alias; discard matches scoped to a different library.
                Tag exactMatchTag = bestTagByExactName.get(normalizedName);
                Tag selectedTag = isUsableInLibrary(exactMatchTag, bookLibraryId) ? exactMatchTag : null;
                if (selectedTag == null) {
                    Tag aliasMatchTag = bestTagByAlias.get(normalizedName);
                    if (isUsableInLibrary(aliasMatchTag, bookLibraryId)) {
                        selectedTag = aliasMatchTag;
                    }
                }
                if (selectedTag != null) {
                    matchedTagsByName.put(normalizedName, selectedTag);
                }
            }
        }
        return matchedTagsByName;
    }

    private static boolean isUsableInLibrary(Tag tag, UUID libraryId) {
        return tag != null && (tag.getLibrary() == null || tag.getLibrary().getId().equals(libraryId));
    }

    private static Tag preferHigherPriorityTag(Tag a, Tag b, UUID libraryId) {
        int rankA = libraryPriorityRank(a, libraryId);
        int rankB = libraryPriorityRank(b, libraryId);
        return rankB < rankA ? b : a;
    }

    private static int libraryPriorityRank(Tag tag, UUID libraryId) {
        if (tag.getLibrary() != null && tag.getLibrary().getId().equals(libraryId)) return 0;
        if (tag.getLibrary() == null) return 1;
        return 2;
    }

    /** Also replaces plural forms of {@code name}. Returns the number of books updated. */
    @Transactional
    public int replaceDescriptionTagCandidateWithTags(UUID ownerId, String name, Collection<UUID> tagIds, int limit) {
        List<Tag> tags = tagRepository.findAllById(tagIds);
        if (tags.isEmpty()) {
            return 0;
        }
        Set<String> names = new HashSet<>(TagNameNormalizer.pluralsOf(name));
        names.add(name);
        // Scope to the tag's library (if any) so every fetched book is eligible for update.
        UUID libraryId = tags.stream().map(Tag::getLibrary).filter(Objects::nonNull).map(Library::getId).findFirst().orElse(null);
        List<Book> books = libraryId == null
                ? bookRepository.findByAnyDescriptionTagCandidate(names, ownerId, Limit.of(limit))
                : bookRepository.findByAnyDescriptionTagCandidateInLibrary(names, ownerId, libraryId, Limit.of(limit));
        for (Book book : books) {
            book.getDescriptionTagCandidates().removeIf(names::contains);
            if (book.getDescriptionTags() == null) {
                book.setDescriptionTags(new ArrayList<>());
            }
            List<Tag> added = tags.stream()
                    .filter(tag -> Stream.concat(book.getTags() == null ? Stream.empty() : book.getTags().stream(), book.getDescriptionTags().stream())
                            .noneMatch(known -> known.getId().equals(tag.getId())))
                    .toList();
            if (!added.isEmpty()) {
                book.getDescriptionTags().addAll(added);
                bookImpliedTagService.refreshImpliedTags(book);
            }
        }
        bookRepository.saveAll(books);
        return books.size();
    }

    /** Populates missing description hashes and queues non-empty books for extraction. */
    @Transactional
    public int backfillDescriptionHashes(int limit) {
        List<BookRepository.BookDescriptionProjection> books = bookRepository.findWithoutDescriptionHash(Limit.of(limit));
        for (BookRepository.BookDescriptionProjection book : books) {
            bookRepository.backfillDescriptionHash(book.getId(),
                    DescriptionHashUtils.hash(book.getDescriptionHtml(), book.getShortDescriptionHtml()),
                    DescriptionHashUtils.hasText(book.getDescriptionHtml(), book.getShortDescriptionHtml()));
        }
        return books.size();
    }

    @Transactional(readOnly = true)
    public Page<BookRepository.DescriptionTagCandidateCount> findDescriptionTagCandidateCounts(UUID ownerId, Pageable pageable) {
        return bookRepository.findDescriptionTagCandidateCounts(ownerId, pageable);
    }

    /**
     * Deletes attachment file AFTER the successful commit from the transaction it was called from.
     */
    private void deleteAttachmentFilesAsync(UUID bookId, Set<UUID> attachmentIds) {
        attachmentIds.forEach(attachmentId -> {
            asyncUtils.runAsyncAfterCommitNoTransaction(() -> {
                try {
                    attachmentFileV1RestControllerApiClient.attachmentFileV1RestControllerDelete(attachmentId);
                } catch (Exception e) {
                    log.error("Failed to delete format reference attachment file {} during book {}", attachmentId, bookId, e);
                }
            });
        });
    }
}
