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
package ws.furrify.storage.service.tag.dedupe;

import lombok.extern.slf4j.Slf4j;
import org.openapitools.model.CreateTagDedupeUserWorkerTaskRequest;
import org.openapitools.model.Pageable;
import org.openapitools.model.TagDedupeUserWorkerTaskDTO;
import org.openapitools.model.WorkStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import ws.furrify.core.utils.EntitySpecUtils;
import ws.furrify.core.utils.SecurityContextUtils;
import ws.furrify.openapi.gen.worker.api.TagDedupeUserWorkerTaskV1RestControllerApiClient;
import ws.furrify.storage.domain.book.BookRepository.LibraryOwnerProjection;
import ws.furrify.storage.service.lock.JobLockServiceImpl;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;

import static ws.furrify.core.utils.FeignErrorUtils.describe;
import static ws.furrify.core.utils.FeignErrorUtils.isCircuitBreakerOpen;

/** Periodically creates a worker tag dedupe task for each library with pending work and no unfinished task. */
@Slf4j
@Service
public class TagDedupeScheduler {

    private static final String JOB = "tag-dedupe-scheduler";
    private static final Duration LEASE = Duration.ofMinutes(30);
    private static final int MAX_LIBRARIES = 500;

    private final TagDedupeEntityService tagDedupeEntityService;
    private final TagDedupeUserWorkerTaskV1RestControllerApiClient feignClient;
    private final JobLockServiceImpl jobLocks;
    private final boolean enabled;

    public TagDedupeScheduler(TagDedupeEntityService tagDedupeEntityService,
                              TagDedupeUserWorkerTaskV1RestControllerApiClient feignClient,
                              JobLockServiceImpl jobLocks,
                              @Value("${furrify.tag-dedupe.enabled:true}") boolean enabled) {
        this.tagDedupeEntityService = tagDedupeEntityService;
        this.feignClient = feignClient;
        this.jobLocks = jobLocks;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "${furrify.tag-dedupe.initial-delay-ms:600000}", fixedDelayString = "${furrify.tag-dedupe.interval-ms:3600000}")
    public void scheduleTasks() {
        if (!enabled) return;
        jobLocks.runExclusively(JOB, LEASE, this::scheduleTasksNow);
    }

    private void scheduleTasksNow() {
        List<LibraryOwnerProjection> libraries = tagDedupeEntityService.findLibrariesWithWork(MAX_LIBRARIES);
        for (LibraryOwnerProjection library : libraries) {
            SecurityContextUtils.mockFeignClientSecurityContext(library.getOwnerId());
            try {
                if (hasUnfinishedTask(library)) {
                    continue;
                }
                CreateTagDedupeUserWorkerTaskRequest request = new CreateTagDedupeUserWorkerTaskRequest();
                request.setSourceLibraryReferenceId(library.getLibraryId());
                request.setStartAt(ZonedDateTime.now());
                feignClient.tagDedupeUserWorkerTaskV1RestControllerSave(request);
                log.debug("Created a tag dedupe task for library {}", library.getLibraryId());
            } catch (Exception e) {
                if (isCircuitBreakerOpen(e)) {
                    log.warn("Circuit breaker is OPEN. Cannot create tag dedupe tasks now; next run tries again.");
                    return;
                }
                log.error("Failed to create a tag dedupe task for library {}: {}", library.getLibraryId(), describe(e));
            } finally {
                SecurityContextUtils.clearFeignClientSecurityContext();
            }
        }
    }

    private boolean hasUnfinishedTask(LibraryOwnerProjection library) {
        String spec = EntitySpecUtils.encodeSpecToBase64("sourceLibraryReferenceId = " + library.getLibraryId());
        Pageable newest = new Pageable().page(0).size(1).sort(List.of("createdAt,desc"));
        var page = feignClient.tagDedupeUserWorkerTaskV1RestControllerGetAllPaged(newest, spec).getBody();
        if (page == null || page.getContent() == null || page.getContent().isEmpty()) {
            return false;
        }
        TagDedupeUserWorkerTaskDTO last = page.getContent().getFirst();
        return WorkStatus.NOT_STARTED.equals(last.getStatus()) || WorkStatus.IN_PROGRESS.equals(last.getStatus());
    }
}
