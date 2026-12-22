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
import org.openapitools.model.BookDescriptionTagUserWorkerTaskDTO;
import org.openapitools.model.CreateBookDescriptionTagUserWorkerTaskRequest;
import org.openapitools.model.Pageable;
import org.openapitools.model.WorkStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.core.utils.EntitySpecUtils;
import ws.furrify.core.utils.SecurityContextUtils;
import ws.furrify.openapi.gen.worker.api.BookDescriptionTagUserWorkerTaskV1RestControllerApiClient;
import ws.furrify.storage.domain.book.BookRepository.BookDescriptionTagTaskProjection;
import ws.furrify.storage.dto.book.request.PutBookDescriptionTagsRequest;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.stream.Collectors;

import static ws.furrify.core.utils.FeignErrorUtils.describe;
import static ws.furrify.core.utils.FeignErrorUtils.isCircuitBreakerOpen;

/**
 * Schedules worker tasks to extract tags from book descriptions when they are created or changed.
 *
 * <p>Unlike {@link BookFileGenerationService}, extraction only runs when the description hash changes,
 * and active tasks are never cancelled: a pending task reads the latest text when it starts, while a
 * running task reports the hash it read so {@link BookEntityService#applyDescriptionTags} can requeue
 * if the description changed meanwhile.
 */
@Service
@Slf4j
public class BookDescriptionTagService {

    /** Debounce window so rapid edits produce a single task. */
    private static final Duration DELAY = Duration.ofSeconds(30);
    private static final int MAX_RETRIES = 3;
    private static final int STATUS_BATCH = 100;
    private static final int PROMOTION_BATCH = 200;
    /** Safety cap on promotion batches per call. */
    private static final int MAX_PROMOTION_ROUNDS = 10_000;

    private final BookDescriptionTagUserWorkerTaskV1RestControllerApiClient feignClient;
    private final BookEntityService bookEntityService;
    private final AsyncUtils asyncUtils;
    private final int sweepSize;

    /** Books with a pending delayed trigger on this instance. */
    private final Map<UUID, ScheduledFuture<?>> scheduledTasks = new ConcurrentHashMap<>();

    @Autowired
    public BookDescriptionTagService(BookDescriptionTagUserWorkerTaskV1RestControllerApiClient feignClient,
                                     @Lazy BookEntityService bookEntityService,
                                     AsyncUtils asyncUtils,
                                     @Value("${furrify.description-tags.sweep-size:1000}") int sweepSize) {
        this.feignClient = feignClient;
        this.bookEntityService = bookEntityService;
        this.asyncUtils = asyncUtils;
        this.sweepSize = sweepSize;
    }

    /** Queues tag extraction after a description change commit, unless a task is already active. */
    public void requestExtraction(UUID bookId) {
        if (bookEntityService.tryMarkNeedsDescriptionTagsIfIdle(bookId)) {
            log.debug("Description of book {} changed: scheduling its tag extraction", bookId);
            scheduleTaskCreation(bookId);
        } else {
            log.debug("Description of book {} changed while a task has it: that task covers it", bookId);
        }
    }

    /** Schedules task creation unless a timer is already pending for this book (never resets an active timer). */
    private void scheduleTaskCreation(UUID bookId) {
        scheduledTasks.computeIfAbsent(bookId, id -> asyncUtils.runAsyncLaterNoTransaction(() -> this.createWorkerTask(id), DELAY));
    }

    private void createWorkerTask(UUID bookId) {
        scheduledTasks.remove(bookId);

        UUID ownerId = bookEntityService.claimBookForDescriptionTagsAndGetOwner(bookId);
        if (ownerId == null) {
            log.debug("Book {} no longer waits for a description tag task. Skipping.", bookId);
            return;
        }

        SecurityContextUtils.mockFeignClientSecurityContext(ownerId);
        try {
            CreateBookDescriptionTagUserWorkerTaskRequest request = new CreateBookDescriptionTagUserWorkerTaskRequest();
            request.setSourceBookReferenceId(bookId);
            request.setStartAt(ZonedDateTime.now());

            var response = feignClient.bookDescriptionTagUserWorkerTaskV1RestControllerSave(request).getBody();
            if (response == null || response.getId() == null) {
                throw new IllegalStateException("the worker answered without a task");
            }
            log.debug("Created description tag task {} for book {}", response.getId(), bookId);
            bookEntityService.assignDescriptionTagTask(bookId, response.getId());
        } catch (Exception e) {
            if (isCircuitBreakerOpen(e)) {
                log.warn("Circuit breaker is OPEN. Cannot create a description tag task for book {}. Will retry later.", bookId);
            } else {
                log.error("Failed to create a description tag task for book {}: {}", bookId, describe(e));
            }
            bookEntityService.markNeedsDescriptionTagsKeepingRetries(bookId);
        } finally {
            SecurityContextUtils.clearFeignClientSecurityContext();
        }
    }

    public boolean applyResult(UUID bookId, PutBookDescriptionTagsRequest request) {
        return bookEntityService.applyDescriptionTags(bookId, request.getTaskId(), request.getProcessedDescriptionHash(), request.getCandidates());
    }

    /** Schedules waiting books and reconciles active tasks (retries failed, cancelled, or missing tasks up to {@link #MAX_RETRIES} times). */
    @Scheduled(fixedDelay = 60000)
    public void schedulePendingAndCheckActiveTasks() {
        bookEntityService.findBookIdsNeedingDescriptionTags(sweepSize).forEach(bookId -> {
            if (!scheduledTasks.containsKey(bookId)) {
                scheduleTaskCreation(bookId);
            }
        });

        Map<UUID, List<BookDescriptionTagTaskProjection>> byOwner = bookEntityService.findBooksWithActiveDescriptionTagTask(sweepSize)
                .stream()
                .collect(Collectors.groupingBy(BookDescriptionTagTaskProjection::getOwnerId));

        for (Map.Entry<UUID, List<BookDescriptionTagTaskProjection>> entry : byOwner.entrySet()) {
            List<BookDescriptionTagTaskProjection> books = entry.getValue();
            for (int i = 0; i < books.size(); i += STATUS_BATCH) {
                if (!tryRetryFailedAndClearCompletedTasks(entry.getKey(), books.subList(i, Math.min(i + STATUS_BATCH, books.size())))) {
                    return; // Worker unreachable; wait for the next scheduled run.
                }
            }
        }
    }

    private boolean tryRetryFailedAndClearCompletedTasks(UUID ownerId, List<BookDescriptionTagTaskProjection> books) {
        String spec = books.stream()
                .map(BookDescriptionTagTaskProjection::getActiveDescriptionTagTaskId)
                .filter(Objects::nonNull)
                .distinct()
                .map(id -> "id = " + id)
                .collect(Collectors.joining(" || "));
        if (spec.isEmpty()) {
            return true;
        }

        SecurityContextUtils.mockFeignClientSecurityContext(ownerId);
        try {
            var page = feignClient.bookDescriptionTagUserWorkerTaskV1RestControllerGetAllPaged(
                    new Pageable().page(0).size(STATUS_BATCH), EntitySpecUtils.encodeSpecToBase64(spec)).getBody();
            Map<UUID, BookDescriptionTagUserWorkerTaskDTO> tasks = (page != null && page.getContent() != null ? page.getContent() : Collections.<BookDescriptionTagUserWorkerTaskDTO>emptyList())
                    .stream()
                    .collect(Collectors.toMap(BookDescriptionTagUserWorkerTaskDTO::getId, task -> task, (a, b) -> a));

            for (BookDescriptionTagTaskProjection book : books) {
                BookDescriptionTagUserWorkerTaskDTO task = tasks.get(book.getActiveDescriptionTagTaskId());
                if (task == null || WorkStatus.FAILED.equals(task.getStatus()) || WorkStatus.CANCELLED.equals(task.getStatus())) {
                    retryOrFailTask(book);
                } else if (WorkStatus.COMPLETED.equals(task.getStatus())) {
                    // Task completed without calling back; clear the stale pointer and keep existing tags.
                    bookEntityService.clearDescriptionTagTask(book.getId(), book.getActiveDescriptionTagTaskId());
                }
            }
            return true;
        } catch (Exception e) {
            if (isCircuitBreakerOpen(e)) {
                log.warn("Circuit breaker is OPEN. Cannot check description tag tasks of owner {}. Stopping checks for this cycle.", ownerId);
            } else {
                log.error("Failed to check description tag tasks of owner {}: {}", ownerId, describe(e));
            }
            return false;
        } finally {
            SecurityContextUtils.clearFeignClientSecurityContext();
        }
    }

    private void retryOrFailTask(BookDescriptionTagTaskProjection book) {
        int retries = book.getDescriptionTagRetryCount() != null ? book.getDescriptionTagRetryCount() : 0;
        if (retries >= MAX_RETRIES) {
            log.error("Book {} exceeded max description tag retries ({}/{}). Giving up until its description changes.", book.getId(), retries, MAX_RETRIES);
            bookEntityService.markDescriptionTagExtractionFailed(book.getId());
            return;
        }
        log.warn("Description tag task {} of book {} failed, was cancelled or is gone (attempt {}/{}). Rescheduling...",
                book.getActiveDescriptionTagTaskId(), book.getId(), retries + 1, MAX_RETRIES);
        bookEntityService.incrementDescriptionTagRetryCount(book.getId());
        bookEntityService.clearDescriptionTagTask(book.getId(), book.getActiveDescriptionTagTaskId());
        bookEntityService.markNeedsDescriptionTagsKeepingRetries(book.getId());
        scheduleTaskCreation(book.getId());
    }

    /** Cancels local timers and worker tasks for bulk-removed books. Best effort. */
    public void forgetRemovedBooks(Collection<UUID> bookIds, Map<UUID, List<UUID>> tasksByOwner) {
        for (UUID bookId : bookIds) {
            ScheduledFuture<?> pending = scheduledTasks.remove(bookId);
            if (pending != null) pending.cancel(false);
        }
        tasksByOwner.forEach((ownerId, taskIds) -> {
            if (taskIds.isEmpty()) return;
            SecurityContextUtils.mockFeignClientSecurityContext(ownerId);
            try {
                feignClient.bookDescriptionTagUserWorkerTaskV1RestControllerCancelBulk(taskIds);
            } catch (Exception e) {
                log.warn("Could not cancel {} description tag tasks of removed books: {}", taskIds.size(), describe(e));
            } finally {
                SecurityContextUtils.clearFeignClientSecurityContext();
            }
        });
    }

    /** Retries one replacement batch on optimistic lock conflicts (e.g. a tag and its alias created together). */
    private int replaceCandidateBatchWithRetry(UUID ownerId, String normalizedName, Collection<UUID> tagIds) {
        for (int attempt = 1; ; attempt++) {
            try {
                return bookEntityService.replaceDescriptionTagCandidateWithTags(ownerId, normalizedName, tagIds, PROMOTION_BATCH);
            } catch (OptimisticLockingFailureException e) {
                if (attempt >= 5) throw e;
                try {
                    Thread.sleep(100L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** Call after commit so books are updated without re-running worker extraction. */
    public void replaceCandidateWithTags(UUID ownerId, String normalizedName, Collection<UUID> tagIds) {
        if (ownerId == null || normalizedName == null) {
            return;
        }
        int total = 0;
        try {
            for (int round = 0; round < MAX_PROMOTION_ROUNDS; round++) {
                int changed = replaceCandidateBatchWithRetry(ownerId, normalizedName, tagIds);
                total += changed;
                if (changed < PROMOTION_BATCH) {
                    break;
                }
            }
        } catch (Exception e) {
            log.error("Failed to give books the new tags {} for description tag candidate '{}': {}", tagIds, normalizedName, e.getMessage(), e);
        }
        if (total > 0) {
            log.info("{} books got tags {} for their description tag candidate '{}'", total, tagIds, normalizedName);
        }
    }
}
