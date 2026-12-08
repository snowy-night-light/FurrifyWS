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
package ws.furrify.storage.domain.book.chapter.version;

import java.util.Map;
import java.util.UUID;

/** Queries of {@link BookChapterVersionRepository} that need a statement built at runtime. */
public interface BookChapterVersionRepositoryCustom {

    /**
     * Set these versions' numbers (version id → number) in one bulk update per 200 versions. A bulk update:
     * the column isn't written by entity saves ({@code updatable = false}). Returns the rows updated.
     */
    int updateChapterVersions(Map<UUID, Integer> numbers);
}
