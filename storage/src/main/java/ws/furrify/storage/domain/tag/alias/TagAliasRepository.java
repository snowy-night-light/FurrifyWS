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
package ws.furrify.storage.domain.tag.alias;

import org.springframework.stereotype.Repository;
import ws.furrify.core.entity.BaseEntityRepository;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@Repository
public interface TagAliasRepository extends BaseEntityRepository<TagAlias> {

    @Modifying
    @Query("DELETE FROM TagAlias a WHERE a.targetTag.id IN :tags")
    int deleteByTargetTags(@Param("tags") List<UUID> tags);

    /** Fetches matching aliases with their target tags. */
    @Query("SELECT a FROM TagAlias a JOIN FETCH a.targetTag WHERE a.ownerId = :ownerId AND a.normalizedAlias IN :names")
    List<TagAlias> findByOwnerAndNormalizedAliases(@Param("ownerId") UUID ownerId, @Param("names") Collection<String> names);

    /** Fetches matching aliases whose target tag is scoped to the library or is a global tag of the owner. */
    @Query("SELECT a FROM TagAlias a JOIN FETCH a.targetTag t WHERE a.normalizedAlias IN :names AND (t.library.id = :library OR (t.library IS NULL AND t.ownerId = :ownerId))")
    List<TagAlias> findUsableByNormalizedAliases(@Param("ownerId") UUID ownerId, @Param("library") UUID library, @Param("names") Collection<String> names);

    /** Aliases are globally unique across users; eagerly fetches {@code targetTag}. */
    @Query("SELECT a FROM TagAlias a JOIN FETCH a.targetTag WHERE a.alias = :alias")
    java.util.Optional<TagAlias> findByAliasText(@Param("alias") String alias);
}
