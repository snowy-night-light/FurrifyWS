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

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeVerdict;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Worker decision payload for a single description tag candidate. */
@Data
public class TagDedupeDecisionRequest {
    @NotBlank
    private String candidateName;
    /** Existing tag ID; null for {@code NO_MATCH} or when using {@code matchedName}. */
    private UUID tagId;
    /** Common candidate name to match when {@code tagId} is null. */
    private String matchedName;
    @NotNull
    private TagDedupeVerdict verdict;
    private Double confidence;
    private String reason;
    private String model;
    /** Apply automatically without user review when true. */
    private Boolean autoApply;
    /** Trimmed tag name without extra words (e.g. "fantasy" for "fantasy themes"). */
    private String suggestedName;

    /** Additional tags a multi-tag candidate splits into alongside {@code tagId}. */
    private List<String> otherTagNames;
    /** Suggested categories for new tags in {@code otherTagNames}. */
    private Map<String, String> otherTagCategories;
    /** Suggested category name when creating a tag for {@code matchedName}. */
    private String suggestedCategory;
    private Long books;
}
