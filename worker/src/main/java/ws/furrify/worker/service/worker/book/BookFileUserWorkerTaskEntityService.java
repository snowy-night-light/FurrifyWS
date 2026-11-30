/*
 * furrify-worker-service - Furrify Workspace Project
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
package ws.furrify.worker.service.worker.book;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.openapitools.model.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.core.entity.BaseEntityRepository;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.exception.Errors;
import ws.furrify.core.exception.ReferenceNotFoundException;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.core.utils.EntitySpecUtils;
import ws.furrify.core.utils.SecurityContextUtils;
import ws.furrify.openapi.gen.storage.api.BookChapterV1RestControllerApiClient;
import ws.furrify.openapi.gen.storage.api.BookChapterVersionV1RestControllerApiClient;
import ws.furrify.openapi.gen.storage.api.BookV1RestControllerApiClient;
import ws.furrify.worker.domain.worker.WorkStatus;
import ws.furrify.worker.domain.worker.book.BookFileUserWorkerTask;
import ws.furrify.worker.dto.worker.book.BookFileUserWorkerTaskDTO;
import ws.furrify.worker.dto.worker.book.request.PatchBookFileUserWorkerTaskRequest;
import ws.furrify.worker.generator.BookFileWorkerGenerator;
import ws.furrify.worker.service.worker.AttachmentService;
import ws.furrify.worker.service.worker.UserWorkerTaskBaseEntityService;
import ws.furrify.worker.shared.plugin.exception.WorkerErrors;

import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static ws.furrify.worker.domain.worker.WorkStatus.IN_PROGRESS;

@Service
@Slf4j
public class BookFileUserWorkerTaskEntityService extends UserWorkerTaskBaseEntityService<BookFileUserWorkerTask, BookFileUserWorkerTaskDTO, PatchBookFileUserWorkerTaskRequest> {

    private final List<BookFileWorkerGenerator> generators;
    private final BookV1RestControllerApiClient bookV1RestControllerApiClient;
    private final BookChapterV1RestControllerApiClient bookChapterV1RestControllerApiClient;
    private final BookChapterVersionV1RestControllerApiClient bookChapterVersionV1RestControllerApiClient;
    private final AttachmentService attachmentService;

    @Autowired
    public BookFileUserWorkerTaskEntityService(BaseEntityRepository<BookFileUserWorkerTask> entityRepository, BaseDTOMapper<BookFileUserWorkerTask, BookFileUserWorkerTaskDTO, PatchBookFileUserWorkerTaskRequest> dtoMapper, AsyncUtils asyncUtils, List<BookFileWorkerGenerator> generators, BookV1RestControllerApiClient bookV1RestControllerApiClient, BookChapterV1RestControllerApiClient bookChapterV1RestControllerApiClient, BookChapterVersionV1RestControllerApiClient bookChapterVersionV1RestControllerApiClient, AttachmentService attachmentService) {
        super(entityRepository, dtoMapper, asyncUtils);
        this.generators = generators;
        this.bookV1RestControllerApiClient = bookV1RestControllerApiClient;
        this.bookChapterV1RestControllerApiClient = bookChapterV1RestControllerApiClient;
        this.bookChapterVersionV1RestControllerApiClient = bookChapterVersionV1RestControllerApiClient;
        this.attachmentService = attachmentService;
    }

    @Value("${furrify.worker.tasks.book.max-concurrent:1}")
    private int maxConcurrentTasks;

    @Value("${furrify.worker.tasks.book.enabled:true}")
    private boolean enabled;
    private final AtomicBoolean disabledLogged = new AtomicBoolean();

    @Override
    protected boolean areRequiredServicesOnline() {
        return super.areRequiredServicesOnline() && isAttachmentServiceOnline();
    }

    @Override
    protected String getRequiredServicesStatusMessage() {
        if (!isStorageServiceOnline()) {
            return "Storage service [" + getStorageServiceName() + "] is not online.";
        }
        if (!isAttachmentServiceOnline()) {
            return "Attachment service [" + getAttachmentServiceName() + "] is not online.";
        }
        return null;
    }

    @Override
    protected BookFileUserWorkerTaskDTO handleCreate(BookFileUserWorkerTaskDTO dto) {
        try {
            if (bookV1RestControllerApiClient.bookV1RestControllerGetById(dto.getSourceBookReferenceId()).getBody() == null) {
                throw new ReferenceNotFoundException(Errors.REFERENCE_NOT_FOUND.getErrorMessage(dto.getSourceBookReferenceId()));
            }
        } catch (feign.FeignException.NotFound e) {
            throw new ReferenceNotFoundException(Errors.REFERENCE_NOT_FOUND.getErrorMessage(dto.getSourceBookReferenceId()));
        }

        return super.handleCreate(dto);
    }

    @Override
    @Transactional
    protected BookFileUserWorkerTaskDTO handlePatch(UUID id, PatchBookFileUserWorkerTaskRequest patchDto) {
        BookFileUserWorkerTaskDTO bookFileUserWorkerTaskDTO = getById(id);
        if (bookFileUserWorkerTaskDTO.getStatus() == IN_PROGRESS) {
            throw new ServiceLogicException(WorkerErrors.TASK_DOESNT_ALLOW_UPDATE_WITH_STATUS.getErrorMessage(id, bookFileUserWorkerTaskDTO.getStatus().name()));
        }

        bookFileUserWorkerTaskDTO.setStatus(WorkStatus.NOT_STARTED);

        return super.handlePatch(id, patchDto);
    }

    @Override
    protected void processTask(BookFileUserWorkerTaskDTO task) {
        SecurityContextUtils.mockFeignClientSecurityContext(task.getOwnerId());
        try {
            UUID bookId = task.getSourceBookReferenceId();

            BookDTO bookDto;
            try {
                bookDto = bookV1RestControllerApiClient.bookV1RestControllerGetById(bookId).getBody();
            } catch (Exception e) {
                if (isServiceUnavailable(e)) {
                    log.warn("Task {}: Storage service unavailable, will retry on next poll. Cause: {}", task.getId(), rootCauseMessage(e));
                    rescheduleTask(task, "Storage service unavailable");
                    return;
                }
                failTask(task, "Failed to fetch book: " + e.getMessage(), e);
                return;
            }
            if (bookDto == null) {
                failTask(task, Errors.REFERENCE_NOT_FOUND.getErrorMessage(bookId));
                return;
            }

            List<BookFileWorkerGenerator.ChapterData> chapterDataList;
            try {
                chapterDataList = fetchChapterData(bookId);
            } catch (Exception e) {
                if (isServiceUnavailable(e)) {
                    log.warn("Task {}: Storage service unavailable while fetching chapters, will retry on next poll. Cause: {}", task.getId(), rootCauseMessage(e));
                    rescheduleTask(task, "Storage service unavailable");
                    return;
                }
                failTask(task, "Failed to fetch chapter data: " + e.getMessage(), e);
                return;
            }

            // The book keeps its current files while the new ones are generated. Storage deletes the
            // replaced ones when the new set is saved below; files uploaded by a run that doesn't get
            // that far are deleted here, so neither a failure nor a cancellation leaves files behind.
            Map<String, UUID> formatReferenceIds = new HashMap<>();
            boolean delivered = false;
            try {
                for (var generator : generators) {
                    if (Thread.currentThread().isInterrupted()) {
                        log.warn("Task thread interrupted for task {}", task.getId());
                        return;
                    }
                    try {
                        UUID formatId = generator.generate(task, bookDto, chapterDataList);
                        if (formatId != null) {
                            formatReferenceIds.put(generator.getExtension(), formatId);
                        }
                    } catch (RuntimeException e) {
                        Throwable cause = e.getCause();
                        while (cause != null && !(cause instanceof InterruptedException)) {
                            cause = cause.getCause();
                        }
                        if (Thread.currentThread().isInterrupted() || cause != null) {
                            log.warn("Task thread interrupted during generation for task {}", task.getId());
                        } else {
                            log.error("Generation failed for task {}", task.getId(), e);
                            failTask(task, e.getMessage() != null ? e.getMessage() : e.getClass().getName(), e);
                        }
                        return;
                    }
                }

                try {
                    PutBookWorkerTaskRequest putRequest = getPutBookWorkerTaskRequest(formatReferenceIds);

                    ResponseEntity<Void> response = bookV1RestControllerApiClient.bookV1RestControllerUpdateWorkerTaskInfo(
                            task.getSourceBookReferenceId(),
                            putRequest
                    );

                    if (!response.getStatusCode().is2xxSuccessful()) {
                        log.error("Failed to update storage service with new formats for book {}: Status code {}", task.getSourceBookReferenceId(), response.getStatusCode());
                        failTask(task, "Failed to contact storage service to update book formats: Status code " + response.getStatusCode());
                        return;
                    }
                    delivered = true;
                } catch (Exception e) {
                    Throwable cause = e.getCause();
                    while (cause != null && !(cause instanceof feign.FeignException)) {
                        cause = cause.getCause();
                    }
                    if (cause instanceof feign.FeignException feignException) {
                        log.error("Failed to update storage service with new formats for book {}: HTTP {} - {}", task.getSourceBookReferenceId(), feignException.status(), feignException.contentUTF8(), e);
                        failTask(task, "Failed to contact storage service to update book formats: HTTP " + feignException.status() + " - " + feignException.contentUTF8());
                    } else {
                        String errorMessage = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                        log.error("Failed to update storage service with new formats for book {}: {}", task.getSourceBookReferenceId(), errorMessage, e);
                        failTask(task, "Failed to contact storage service to update book formats: " + errorMessage);
                    }
                    return;
                }
            } finally {
                if (!delivered) {
                    deleteUndeliveredFiles(task, formatReferenceIds);
                }
            }

            task.setFormatReferenceIds(formatReferenceIds);
            succeedTask(task);
        } finally {
            SecurityContextUtils.clearFeignClientSecurityContext();
        }
    }

    private List<BookFileWorkerGenerator.ChapterData> fetchChapterData(UUID bookId) {
        Pageable pageable = new Pageable().page(0).size(1000);

        String chapterSpec = "book.id = " + bookId;
        String encodedChapterSpec = EntitySpecUtils.encodeSpecToBase64(chapterSpec);

        var chaptersResponse = bookChapterV1RestControllerApiClient.bookChapterV1RestControllerGetAllPaged(pageable, encodedChapterSpec).getBody();

        List<BookChapterDTO> chapters;
        if (chaptersResponse != null && chaptersResponse.getContent() != null) {
            chapters = chaptersResponse.getContent();
        } else {
            chapters = Collections.emptyList();
        }

        List<BookFileWorkerGenerator.ChapterData> chapterDataList = new ArrayList<>();
        for (BookChapterDTO chapter : chapters) {
            String versionSpec = "chapter.id = " + chapter.getId();
            String encodedVersionSpec = EntitySpecUtils.encodeSpecToBase64(versionSpec);

            var versionsResponse = bookChapterVersionV1RestControllerApiClient.bookChapterVersionV1RestControllerGetAllPaged(pageable, encodedVersionSpec).getBody();

            List<BookChapterVersionDTO> versions;
            if (versionsResponse != null && versionsResponse.getContent() != null) {
                versions = versionsResponse.getContent();
            } else {
                versions = Collections.emptyList();
            }

            if (versions.isEmpty()) {
                continue;
            }

            BookChapterVersionDTO latestVersion = versions.stream()
                    .max(Comparator.comparing(v -> {
                        if (v.getContentUpdatedAt() != null) {
                            return v.getContentUpdatedAt();
                        } else {
                            return v.getCreatedAt() != null ? v.getCreatedAt() : ZonedDateTime.now().minusYears(100);
                        }
                    }))
                    .orElse(null);

            chapterDataList.add(new BookFileWorkerGenerator.ChapterData(chapter, latestVersion));
        }

        return chapterDataList;
    }

    /**
     * Files this run uploaded that the book never got: nothing references them, so remove them.
     * A failed save may still have reached storage (e.g. a timeout on the response), so the book
     * is checked first; when that can't be confirmed the files are kept, a stray file being
     * better than a book pointing at deleted ones.
     */
    private void deleteUndeliveredFiles(BookFileUserWorkerTaskDTO task, Map<String, UUID> uploaded) {
        if (uploaded.isEmpty()) {
            return;
        }
        try {
            BookDTO current = bookV1RestControllerApiClient.bookV1RestControllerGetById(task.getSourceBookReferenceId()).getBody();
            if (current != null && current.getFormatReferenceIds() != null
                    && current.getFormatReferenceIds().values().stream().anyMatch(uploaded::containsValue)) {
                log.warn("Task {}: storage did save the new files despite the error, keeping them", task.getId());
                return;
            }
        } catch (feign.FeignException.NotFound e) {
            // book deleted meanwhile: nothing can reference the files
        } catch (Exception e) {
            log.warn("Task {}: could not check whether book {} uses the uploaded files, keeping them: {}",
                    task.getId(), task.getSourceBookReferenceId(), e.getMessage());
            return;
        }
        for (Map.Entry<String, UUID> file : uploaded.entrySet()) {
            if (attachmentService.deleteAttachment(file.getValue(), task.getOwnerId(), false)) {
                log.debug("Task {}: deleted undelivered {} file {}", task.getId(), file.getKey(), file.getValue());
            } else {
                log.warn("Task {}: could not delete undelivered {} file {}, it is left in the attachment service",
                        task.getId(), file.getKey(), file.getValue());
            }
        }
    }

    private static @NonNull PutBookWorkerTaskRequest getPutBookWorkerTaskRequest(Map<String, UUID> formatReferenceIds) {
        PutBookWorkerTaskRequest putRequest = new PutBookWorkerTaskRequest();
        putRequest.setFormatReferenceIds(new HashMap<>(formatReferenceIds));
        putRequest.setActiveWorkerTaskId(null);

        return putRequest;
    }

    @Override
    protected int getMaxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    @Override
    protected boolean isProcessingEnabled() {
        if (!enabled && disabledLogged.compareAndSet(false, true)) {
            log.warn("Book file generation is disabled (FURRIFY_WORKER_TASKS_BOOK_ENABLED=false): its tasks stay queued");
        }
        return enabled;
    }

    @Override
    protected long getTaskTimeoutSeconds() {
        return 24 * 60 * 60;
    }

    @Override
    protected void onTaskCancelledOnShutdown(BookFileUserWorkerTaskDTO task) {
    }

    /**
     * Returns true when the exception chain indicates the downstream service is transiently
     * unavailable (circuit open or no load-balancer instance), so the task can be silently
     * rescheduled instead of marked as FAILED.
     */
    private static boolean isServiceUnavailable(Throwable t) {
        Throwable cause = t;
        while (cause != null) {
            if (cause instanceof io.github.resilience4j.circuitbreaker.CallNotPermittedException) {
                return true;
            }
            if (cause instanceof feign.FeignException.ServiceUnavailable) {
                return true;
            }
            if (cause instanceof feign.RetryableException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static String rootCauseMessage(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage();
    }
}