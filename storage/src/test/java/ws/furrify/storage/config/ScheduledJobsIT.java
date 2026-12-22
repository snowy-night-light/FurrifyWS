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
package ws.furrify.storage.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import tools.jackson.databind.json.JsonMapper;
import ws.furrify.testcore.controller.BaseControllerTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduledJobsIT extends BaseControllerTest {

    @Autowired
    private ThreadPoolTaskScheduler scheduler;
    @Autowired
    private List<ScheduledTaskHolder> holders;

    @Autowired
    protected ScheduledJobsIT(JsonMapper jsonMapper) {
        super(jsonMapper);
    }

    @Override
    protected String getControllerPath() {
        return "";
    }

    /** Without a thread per job, a slow job silently blocks the others. */
    @Test
    void everyJobHasItsOwnThread() {
        int jobs = holders.stream().mapToInt(holder -> holder.getScheduledTasks().size()).sum();
        int threads = scheduler.getScheduledThreadPoolExecutor().getCorePoolSize();
        assertTrue(jobs > 1 && threads >= jobs, jobs + " jobs, " + threads + " threads: raise spring.task.scheduling.pool.size");
    }
}
