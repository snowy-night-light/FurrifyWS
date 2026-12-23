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
package ws.furrify.storage.domain.tag.dedupe;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ws.furrify.core.entity.BaseEntityRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TagDedupeDecisionRepository extends BaseEntityRepository<TagDedupeDecision> {

    @Query("SELECT d FROM TagDedupeDecision d WHERE d.libraryId = :library AND d.candidateName = :name")
    Optional<TagDedupeDecision> findByLibraryAndCandidate(@Param("library") UUID library, @Param("name") String name);

    /** Applied {@code IMPLIES} decisions for {@code names}; non-empty {@code otherTagNames} denote splits. */
    @Query("SELECT d FROM TagDedupeDecision d WHERE d.libraryId = :library AND d.candidateName IN :names"
            + " AND d.status = ws.furrify.storage.domain.tag.dedupe.TagDedupeStatus.APPLIED"
            + " AND d.verdict = ws.furrify.storage.domain.tag.dedupe.TagDedupeVerdict.IMPLIES")
    List<TagDedupeDecision> findAppliedImplies(@Param("library") UUID library, @Param("names") Collection<String> names);

    @Modifying
    @Query("DELETE FROM TagDedupeDecision d WHERE d.libraryId = :library")
    int deleteByLibrary(@Param("library") UUID library);
}
