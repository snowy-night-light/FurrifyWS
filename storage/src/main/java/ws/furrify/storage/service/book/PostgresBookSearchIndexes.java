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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import ws.furrify.core.database.CustomIndexInitializer;

import java.util.List;

/**
 * Creates PostgreSQL indexes that Hibernate cannot generate: {@code pg_trgm} GIN indexes for
 * case-insensitive book text search ({@code lower(...) LIKE}) and a hash index on
 * {@code source.data_url} so long URLs can be matched with {@code =}.
 */
@Slf4j
@Component
class PostgresBookSearchIndexes extends CustomIndexInitializer {

    private static final String POSTGRESQL = "PostgreSQL";
    private static final String SOURCE_DATA_URL_INDEX = "idx_source_data_url";

    /** Index name and SQL expression matching Hibernate's generated query. */
    static final List<String[]> INDEXES = List.of(
            new String[]{"idx_book_title_trgm", "lower(title)"},
            new String[]{"idx_book_short_description_trgm", "lower(short_description_html)"},
            new String[]{"idx_book_description_trgm", "lower(description_html)"});

    PostgresBookSearchIndexes(JdbcTemplate jdbc) {
        super(jdbc);
    }

    @Override
    protected boolean supports(String databaseProductName) {
        return POSTGRESQL.equals(databaseProductName);
    }

    @Override
    protected void createIndexes(JdbcTemplate jdbc) {
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
        for (String[] index : INDEXES) {
            createIfMissing(jdbc, index[0], index[1]);
        }
        createSourceDataUrlHashIndex(jdbc);
    }

    private void createSourceDataUrlHashIndex(JdbcTemplate jdbc) {
        String[] existing = jdbc.query(
                "SELECT i.indisvalid, am.amname FROM pg_class c JOIN pg_index i ON i.indexrelid = c.oid"
                        + " JOIN pg_am am ON am.oid = c.relam WHERE c.relname = ?",
                rs -> rs.next() ? new String[]{String.valueOf(rs.getBoolean(1)), rs.getString(2)} : null,
                SOURCE_DATA_URL_INDEX);
        if (existing != null && "true".equals(existing[0]) && "hash".equals(existing[1])) return;
        if (existing != null) {
            jdbc.execute("DROP INDEX CONCURRENTLY IF EXISTS " + SOURCE_DATA_URL_INDEX); // Drop invalid or old btree index.
        }
        log.info("Making source data_url hash index {} (once; URL lookups are slow until it is done)", SOURCE_DATA_URL_INDEX);
        long start = System.nanoTime();
        jdbc.execute("CREATE INDEX CONCURRENTLY IF NOT EXISTS " + SOURCE_DATA_URL_INDEX + " ON source USING hash (data_url)");
        log.info("Source data_url hash index {} made in {} s", SOURCE_DATA_URL_INDEX, (System.nanoTime() - start) / 1_000_000_000);
    }

    private void createIfMissing(JdbcTemplate jdbc, String name, String expression) {
        Boolean valid = jdbc.query("SELECT i.indisvalid FROM pg_class c JOIN pg_index i ON i.indexrelid = c.oid WHERE c.relname = ?",
                rs -> rs.next() ? rs.getBoolean(1) : null, name);
        if (Boolean.TRUE.equals(valid)) return;
        if (Boolean.FALSE.equals(valid)) {
            jdbc.execute("DROP INDEX CONCURRENTLY IF EXISTS " + name); // Drop invalid index left by an interrupted startup.
        }
        log.info("Making book search index {} (once; searches are slow until it is done)", name);
        long start = System.nanoTime();
        jdbc.execute("CREATE INDEX CONCURRENTLY IF NOT EXISTS " + name + " ON book USING gin (" + expression + " gin_trgm_ops)");
        log.info("Book search index {} made in {} s", name, (System.nanoTime() - start) / 1_000_000_000);
    }
}
