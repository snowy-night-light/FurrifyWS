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
package ws.furrify.storage.dto.tag.dedupe;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import ws.furrify.core.entity.dto.UserScopedEntityDTO;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecision;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeStatus;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeVerdict;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@EqualsAndHashCode(callSuper = true)
@Data
@SuperBuilder(toBuilder = true)
@NoArgsConstructor
public class TagDedupeDecisionDTO extends UserScopedEntityDTO<TagDedupeDecision> {
    private UUID libraryId;
    private String candidateName;
    private UUID tagId;
    private String tagName;
    private String suggestedName;
    private List<String> otherTagNames;
    private Map<String, String> otherTagCategories;
    private String suggestedCategory;
    private TagDedupeVerdict verdict;
    private TagDedupeStatus status;
    private Double confidence;
    private String reason;
    private String model;
    private Long books;
}
