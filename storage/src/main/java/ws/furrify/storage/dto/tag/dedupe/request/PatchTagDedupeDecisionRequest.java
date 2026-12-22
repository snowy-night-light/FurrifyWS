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
package ws.furrify.storage.dto.tag.dedupe.request;

import lombok.Data;
import org.openapitools.jackson.nullable.JsonNullable;
import ws.furrify.core.entity.request.BasePatchEntityRequest;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecision;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeStatus;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeVerdict;
import ws.furrify.storage.dto.tag.dedupe.TagDedupeDecisionDTO;

import java.util.List;
import java.util.UUID;

/** User review patch: set {@code status} to {@code APPROVED} or {@code REJECTED}. */
@Data
public class PatchTagDedupeDecisionRequest implements BasePatchEntityRequest<TagDedupeDecision, TagDedupeDecisionDTO> {

    private JsonNullable<TagDedupeStatus> status = JsonNullable.undefined();

    private JsonNullable<UUID> tagId = JsonNullable.undefined();

    /** Category for a newly created tag on approval, overriding the suggested category. */
    private JsonNullable<UUID> categoryId = JsonNullable.undefined();

    /** Approval only: override verdict ({@code ALIAS} or {@code IMPLIES}). */
    private JsonNullable<TagDedupeVerdict> verdict = JsonNullable.undefined();

    /** Approval only: name for the created tag (narrower tag for {@code IMPLIES}, target tag for {@code ALIAS} without {@code tagId}). */
    private JsonNullable<String> name = JsonNullable.undefined();

    /** Approval only: override split target tag names alongside {@code tagId}; empty disables splitting. */
    private JsonNullable<List<String>> otherTagNames = JsonNullable.undefined();

    /** Approval only: if true, {@code tagId} becomes narrower than the candidate tag instead of vice versa. */
    private JsonNullable<Boolean> reversed = JsonNullable.undefined();
}
