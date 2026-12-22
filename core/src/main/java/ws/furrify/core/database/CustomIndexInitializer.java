/*
 * Copyright © 2026 FurrifyWS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ws.furrify.core.database;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Base class for creating database-specific indexes after startup that Hibernate cannot generate
 * automatically (for example, PostgreSQL expression or GIN indexes).
 */
@Slf4j
public abstract class CustomIndexInitializer {

    private final JdbcTemplate jdbc;

    protected CustomIndexInitializer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startBackgroundIndexCreation() {
        Thread.ofVirtual().name(getClass().getSimpleName()).start(this::createMissingIndexes);
    }

    public final void createMissingIndexes() {
        try {
            String database = jdbc.execute((ConnectionCallback<String>) connection -> connection.getMetaData().getDatabaseProductName());
            if (!supports(database)) {
                return;
            }
            createIndexes(jdbc);
        } catch (RuntimeException e) {
            log.warn("{} failed to create custom indexes (will retry on next startup): {}", getClass().getSimpleName(), e.getMessage());
        }
    }

    /** Returns true if this initializer applies to {@code databaseProductName} from JDBC metadata. */
    protected abstract boolean supports(String databaseProductName);

    protected abstract void createIndexes(JdbcTemplate jdbc);
}
