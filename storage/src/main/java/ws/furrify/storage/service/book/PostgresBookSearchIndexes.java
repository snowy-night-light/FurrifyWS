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
 * case-insensitive book text search ({@code lower(...) LIKE}), a hash index on
 * {@code source.data_url} so long URLs can be matched with {@code =}, lowercase btree expression
 * indexes for case-insensitive tag/alias/category lookups ({@code =^}), and a partial index on
 * {@code book_chapter_version (id) WHERE media_missing = true} for missing-image retries.
 */
@Slf4j
@Component
class PostgresBookSearchIndexes extends CustomIndexInitializer {

    private static final String POSTGRESQL = "PostgreSQL";

    /** Index name and SQL expression matching Hibernate's generated query. */
    static final List<String[]> INDEXES = List.of(
            new String[]{"idx_book_title_trgm", "lower(title)"},
            new String[]{"idx_book_short_description_trgm", "lower(short_description_html)"},
            new String[]{"idx_book_description_trgm", "lower(description_html)"});

    private record CustomIndex(String name, String accessMethod, String ddl, String purpose) {
    }

    private static final List<CustomIndex> EXTRA_INDEXES = List.of(
            new CustomIndex("idx_source_data_url", "hash",
                    "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_source_data_url ON source USING hash (data_url)",
                    "source data_url hash index"),
            new CustomIndex("idx_tag_lower_name", "btree",
                    "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_tag_lower_name ON tag (lower(name))",
                    "case-insensitive tag name index"),
            new CustomIndex("idx_tag_alias_lower_alias", "btree",
                    "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_tag_alias_lower_alias ON tag_alias (lower(alias))",
                    "case-insensitive tag alias index"),
            new CustomIndex("idx_tag_category_lower_name", "btree",
                    "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_tag_category_lower_name ON tag_category (lower(name))",
                    "case-insensitive tag category name index"),
            new CustomIndex("idx_bcv_media_missing_id", "btree",
                    "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_bcv_media_missing_id ON book_chapter_version (id) WHERE media_missing = true",
                    "partial missing-media chapter version index"));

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
            createIfMissing(jdbc, index[0], "gin",
                    "CREATE INDEX CONCURRENTLY IF NOT EXISTS " + index[0] + " ON book USING gin (" + index[1] + " gin_trgm_ops)",
                    "book search index");
        }
        for (CustomIndex index : EXTRA_INDEXES) {
            createIfMissing(jdbc, index.name(), index.accessMethod(), index.ddl(), index.purpose());
        }
    }

    private void createIfMissing(JdbcTemplate jdbc, String name, String expectedAccessMethod, String ddl, String purpose) {
        String[] existing = jdbc.query(
                "SELECT i.indisvalid, am.amname FROM pg_class c JOIN pg_index i ON i.indexrelid = c.oid"
                        + " JOIN pg_am am ON am.oid = c.relam WHERE c.relname = ?",
                rs -> rs.next() ? new String[]{String.valueOf(rs.getBoolean(1)), rs.getString(2)} : null,
                name);
        if (existing != null && "true".equals(existing[0]) && expectedAccessMethod.equals(existing[1])) return;
        if (existing != null) {
            jdbc.execute("DROP INDEX CONCURRENTLY IF EXISTS " + name); // Drop invalid index or one with a different access method.
        }
        log.info("Making {} {} (once; lookups are slow until it is done)", purpose, name);
        long start = System.nanoTime();
        jdbc.execute(ddl);
        log.info("Created {} {} in {} s", purpose, name, (System.nanoTime() - start) / 1_000_000_000);
    }
}
