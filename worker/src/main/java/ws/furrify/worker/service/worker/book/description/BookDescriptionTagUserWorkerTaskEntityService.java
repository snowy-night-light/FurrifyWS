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
package ws.furrify.worker.service.worker.book.description;

import lombok.extern.slf4j.Slf4j;
import org.openapitools.model.BookDTO;
import org.openapitools.model.DescriptionTagCandidateRequest;
import org.openapitools.model.PutBookDescriptionTagsRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.core.entity.BaseEntityRepository;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.exception.Errors;
import ws.furrify.core.exception.ReferenceNotFoundException;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.core.utils.DescriptionHashUtils;
import ws.furrify.core.utils.SecurityContextUtils;
import ws.furrify.openapi.gen.storage.api.BookV1RestControllerApiClient;
import ws.furrify.worker.domain.worker.WorkStatus;
import ws.furrify.worker.domain.worker.book.description.BookDescriptionTagUserWorkerTask;
import ws.furrify.worker.dto.worker.book.description.BookDescriptionTagUserWorkerTaskDTO;
import ws.furrify.worker.dto.worker.book.description.request.PatchBookDescriptionTagUserWorkerTaskRequest;
import ws.furrify.worker.service.worker.UserWorkerTaskBaseEntityService;
import ws.furrify.worker.shared.plugin.exception.WorkerErrors;
import ws.furrify.worker.tagging.BookDescriptionTagExtractor;
import ws.furrify.worker.tagging.TagCandidate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static ws.furrify.core.utils.FeignErrorUtils.describe;
import static ws.furrify.core.utils.FeignErrorUtils.isServiceUnavailable;
import static ws.furrify.core.utils.FeignErrorUtils.rootCauseMessage;
import static ws.furrify.worker.domain.worker.WorkStatus.IN_PROGRESS;

/**
 * Fetches the latest book description, extracts tag candidates, and sends them to storage
 * along with the description hash so storage can detect concurrent edits.
 */
@Service
@Slf4j
public class BookDescriptionTagUserWorkerTaskEntityService extends UserWorkerTaskBaseEntityService<BookDescriptionTagUserWorkerTask, BookDescriptionTagUserWorkerTaskDTO, PatchBookDescriptionTagUserWorkerTaskRequest> {

    private static final int MAX_RAW_LENGTH = 255;

    private final BookV1RestControllerApiClient bookV1RestControllerApiClient;
    private final BookDescriptionTagExtractor extractor;

    @Value("${furrify.worker.tasks.description-tags.max-concurrent:2}")
    private int maxConcurrentTasks;

    // When false, tasks stay queued instead of running (e.g. during bulk imports).
    @Value("${furrify.worker.tasks.description-tags.enabled:true}")
    private boolean enabled;
    private final AtomicBoolean disabledLogged = new AtomicBoolean();

    @Autowired
    public BookDescriptionTagUserWorkerTaskEntityService(BaseEntityRepository<BookDescriptionTagUserWorkerTask> entityRepository,
                                                         BaseDTOMapper<BookDescriptionTagUserWorkerTask, BookDescriptionTagUserWorkerTaskDTO, PatchBookDescriptionTagUserWorkerTaskRequest> dtoMapper,
                                                         AsyncUtils asyncUtils,
                                                         BookV1RestControllerApiClient bookV1RestControllerApiClient,
                                                         BookDescriptionTagExtractor extractor) {
        super(entityRepository, dtoMapper, asyncUtils);
        this.bookV1RestControllerApiClient = bookV1RestControllerApiClient;
        this.extractor = extractor;
    }

    @Override
    protected BookDescriptionTagUserWorkerTaskDTO handleCreate(BookDescriptionTagUserWorkerTaskDTO dto) {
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
    protected BookDescriptionTagUserWorkerTaskDTO handlePatch(UUID id, PatchBookDescriptionTagUserWorkerTaskRequest patchDto) {
        BookDescriptionTagUserWorkerTaskDTO task = getById(id);
        if (task.getStatus() == IN_PROGRESS) {
            throw new ServiceLogicException(WorkerErrors.TASK_DOESNT_ALLOW_UPDATE_WITH_STATUS.getErrorMessage(id, task.getStatus().name()));
        }

        task.setStatus(WorkStatus.NOT_STARTED);

        return super.handlePatch(id, patchDto);
    }

    @Override
    protected void processTask(BookDescriptionTagUserWorkerTaskDTO task) {
        SecurityContextUtils.mockFeignClientSecurityContext(task.getOwnerId());
        try {
            UUID bookId = task.getSourceBookReferenceId();

            BookDTO book;
            try {
                book = bookV1RestControllerApiClient.bookV1RestControllerGetById(bookId).getBody();
            } catch (feign.FeignException.NotFound e) {
                failTask(task, Errors.REFERENCE_NOT_FOUND.getErrorMessage(bookId));
                return;
            } catch (Exception e) {
                if (isServiceUnavailable(e)) {
                    log.warn("Task {}: Storage service unavailable, will retry on next poll. Cause: {}", task.getId(), rootCauseMessage(e));
                    rescheduleTask(task, "Storage service unavailable");
                    return;
                }
                failTask(task, "Failed to fetch book: " + describe(e), e);
                return;
            }
            if (book == null) {
                failTask(task, Errors.REFERENCE_NOT_FOUND.getErrorMessage(bookId));
                return;
            }

            // Hash the exact text being extracted so storage can check if it changed.
            String hash = DescriptionHashUtils.hash(book.getDescriptionHtml(), book.getShortDescriptionHtml());
            List<TagCandidate> candidates = extractor.extract(book.getDescriptionHtml(), book.getShortDescriptionHtml());

            if (Thread.currentThread().isInterrupted()) {
                log.warn("Task thread interrupted for task {}", task.getId());
                return;
            }

            PutBookDescriptionTagsRequest request = new PutBookDescriptionTagsRequest();
            request.setTaskId(task.getId());
            request.setProcessedDescriptionHash(hash);
            request.setCandidates(candidates.stream().map(BookDescriptionTagUserWorkerTaskEntityService::toCandidateRequest).toList());

            try {
                bookV1RestControllerApiClient.bookV1RestControllerUpdateDescriptionTags(bookId, request);
            } catch (feign.FeignException.NotFound e) {
                failTask(task, Errors.REFERENCE_NOT_FOUND.getErrorMessage(bookId));
                return;
            } catch (Exception e) {
                if (isServiceUnavailable(e)) {
                    log.warn("Task {}: Storage service unavailable while saving description tags, will retry on next poll. Cause: {}", task.getId(), rootCauseMessage(e));
                    rescheduleTask(task, "Storage service unavailable");
                    return;
                }
                failTask(task, "Failed to send description tags to storage: " + describe(e), e);
                return;
            }

            saveExtractionResult(task.getId(), hash, candidates.size());
            succeedTask(task);
        } finally {
            SecurityContextUtils.clearFeignClientSecurityContext();
        }
    }

    // Save before succeedTask so the fresh copy it loads includes these fields.
    private void saveExtractionResult(UUID taskId, String hash, int candidateCount) {
        asyncUtils.runInTransaction(() -> internalFindById(taskId).ifPresent(current -> {
            current.setProcessedDescriptionHash(hash);
            current.setCandidateCount(candidateCount);
            internalPutById(taskId, current);
        }));
    }

    private static DescriptionTagCandidateRequest toCandidateRequest(TagCandidate candidate) {
        DescriptionTagCandidateRequest request = new DescriptionTagCandidateRequest();
        request.setName(candidate.getName());
        String raw = candidate.getRaw();
        request.setRaw(raw != null && raw.length() > MAX_RAW_LENGTH ? raw.substring(0, MAX_RAW_LENGTH) : raw);
        request.setKeepIfUnmatched(candidate.isKeepIfUnmatched());
        return request;
    }

    @Override
    protected int getMaxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    @Override
    protected boolean isProcessingEnabled() {
        if (!enabled && disabledLogged.compareAndSet(false, true)) {
            log.warn("Description tag extraction is disabled (FURRIFY_WORKER_TASKS_DESCRIPTION_TAGS_ENABLED=false): its tasks stay queued");
        }
        return enabled;
    }

    @Override
    protected long getTaskTimeoutSeconds() {
        return 10 * 60;
    }

    @Override
    protected void onTaskCancelledOnShutdown(BookDescriptionTagUserWorkerTaskDTO task) {
    }
}
