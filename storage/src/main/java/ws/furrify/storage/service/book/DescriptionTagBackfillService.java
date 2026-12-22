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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import ws.furrify.storage.service.lock.JobLockServiceImpl;
import ws.furrify.storage.service.tag.TagAliasEntityService;
import ws.furrify.storage.service.tag.TagEntityService;

import java.time.Duration;
import java.util.function.IntUnaryOperator;

/**
 * Backfills normalized tag/alias names and book description hashes in batches after startup.
 * Stops once nothing remains. Runs on one instance at a time via {@link JobLockServiceImpl}.
 */
@Slf4j
@Service
public class DescriptionTagBackfillService {

    private static final String JOB = "description-tags-backfill";
    private static final Duration LEASE = Duration.ofMinutes(15);
    private static final int BATCH = 500;

    private final TagEntityService tagEntityService;
    private final TagAliasEntityService tagAliasEntityService;
    private final BookEntityService bookEntityService;
    private final JobLockServiceImpl jobLocks;
    private final boolean enabled;
    private final int maxBookBatchesPerRun;

    private volatile boolean tagsDone;
    private volatile boolean booksDone;

    /**
     * {@code furrify.description-tags.backfill.enabled=false} pauses the job;
     * {@code max-book-batches} caps book batches (of 500) per 30 s run so task creation can keep up.
     */
    public DescriptionTagBackfillService(TagEntityService tagEntityService, TagAliasEntityService tagAliasEntityService,
                                         BookEntityService bookEntityService, JobLockServiceImpl jobLocks,
                                         @Value("${furrify.description-tags.backfill.enabled:true}") boolean enabled,
                                         @Value("${furrify.description-tags.backfill.max-book-batches:4}") int maxBookBatchesPerRun) {
        this.tagEntityService = tagEntityService;
        this.tagAliasEntityService = tagAliasEntityService;
        this.bookEntityService = bookEntityService;
        this.jobLocks = jobLocks;
        this.enabled = enabled;
        this.maxBookBatchesPerRun = maxBookBatchesPerRun;
        if (!enabled) log.warn("Description tag backfill is paused (furrify.description-tags.backfill.enabled=false)");
    }

    @Scheduled(initialDelay = 2 * 60 * 1000, fixedDelay = 30 * 1000)
    public void backfill() {
        if (!enabled || (tagsDone && booksDone)) return;
        jobLocks.runExclusively(JOB, LEASE, this::runBackfillBatches);
    }

    private void runBackfillBatches() {
        try {
            if (!tagsDone) {
                int tags = runBatchesUntilDone(tagEntityService::backfillNormalizedNames, Integer.MAX_VALUE);
                int aliases = runBatchesUntilDone(tagAliasEntityService::backfillNormalizedAliases, Integer.MAX_VALUE);
                if (tags + aliases > 0) log.info("Gave {} tags and {} aliases their normalized names", tags, aliases);
                tagsDone = true;
            }
            if (!booksDone) {
                int books = runBatchesUntilDone(bookEntityService::backfillDescriptionHashes, maxBookBatchesPerRun);
                if (books > 0) log.info("Gave {} books their description fingerprint; they wait for description tag tasks", books);
                if (books < maxBookBatchesPerRun * BATCH) {
                    booksDone = true;
                }
            }
        } catch (RuntimeException e) {
            log.error("Description tag backfill failed, it goes on in the next run: {}", e.getMessage(), e);
        }
    }

    private static int runBatchesUntilDone(IntUnaryOperator batch, int maxBatches) {
        int total = 0;
        for (int i = 0; i < maxBatches; i++) {
            int done = batch.applyAsInt(BATCH);
            total += done;
            if (done < BATCH) break;
        }
        return total;
    }
}
