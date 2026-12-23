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
package ws.furrify.storage.domain.tag.implication;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ws.furrify.core.entity.BaseEntityRepository;

import java.util.List;
import java.util.UUID;

@Repository
public interface TagImplicationRepository extends BaseEntityRepository<TagImplication> {

    /** All implication edges owned by {@code ownerId}, projected as ID pairs for in-memory traversal. */
    @Query("SELECT i.narrowerTag.id AS narrowerTagId, i.broaderTag.id AS broaderTagId FROM TagImplication i WHERE i.ownerId = :ownerId")
    List<LinkProjection> findLinksOfOwner(@Param("ownerId") UUID ownerId);

    boolean existsByNarrowerTagIdAndBroaderTagId(UUID narrowerTagId, UUID broaderTagId);

    @Modifying
    @Query("DELETE FROM TagImplication i WHERE i.narrowerTag.id IN :tags OR i.broaderTag.id IN :tags")
    int deleteByTags(@Param("tags") List<UUID> tags);

    interface LinkProjection {
        UUID getNarrowerTagId();

        UUID getBroaderTagId();
    }
}
