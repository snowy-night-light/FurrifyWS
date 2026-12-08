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

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

class BookChapterVersionRepositoryCustomImpl implements BookChapterVersionRepositoryCustom {

    @PersistenceContext
    private EntityManager entityManager;

    /** Versions per statement: two bind parameters each, far below any database's limit. */
    private static final int REORDER_CHAPTER_VERSIONS_CHUNK = 200;

    /**
     * {@code UPDATE ... SET chapterVersion = CASE WHEN v.id = :id0 THEN 1 WHEN v.id = :id1 THEN 2 ... END}: many
     * versions renumbered in one statement. Plain HQL with a standard CASE (no window function, no subquery on
     * the updated table), so it runs on any database Hibernate supports.
     */
    @Override
    public int updateChapterVersions(Map<UUID, Integer> numbers) {
        List<Map.Entry<UUID, Integer>> all = new ArrayList<>(numbers.entrySet());
        int updated = 0;
        for (int start = 0; start < all.size(); start += REORDER_CHAPTER_VERSIONS_CHUNK) {
            List<Map.Entry<UUID, Integer>> chunk = all.subList(start, Math.min(start + REORDER_CHAPTER_VERSIONS_CHUNK, all.size()));
            StringBuilder hql = new StringBuilder("UPDATE BookChapterVersion v SET v.chapterVersion = CASE");
            for (int i = 0; i < chunk.size(); i++) {
                hql.append(" WHEN v.id = :id").append(i).append(" THEN :number").append(i);
            }
            hql.append(" ELSE v.chapterVersion END WHERE v.id IN :ids");

            Query query = entityManager.createQuery(hql.toString());
            List<UUID> ids = new ArrayList<>(chunk.size());
            for (int i = 0; i < chunk.size(); i++) {
                query.setParameter("id" + i, chunk.get(i).getKey());
                query.setParameter("number" + i, chunk.get(i).getValue());
                ids.add(chunk.get(i).getKey());
            }
            query.setParameter("ids", ids);
            updated += query.executeUpdate();
        }
        return updated;
    }
}
