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

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

/** Pending description-tag dedupe work and existing usable tags for a library. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TagDedupeWorkDTO {
    private UUID libraryId;
    private List<DescriptionTagCandidate> candidates;
    private List<ExistingTag> tags;
    /** Most frequent description tag candidates, used as targets when no existing tag matches. */
    private List<DescriptionTagCandidate> commonNames;
    /** Available category names for newly created tags, including empty categories. */
    private List<String> categories;

    /** Unmatched tag name extracted from book descriptions, paired with how many books carry it. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DescriptionTagCandidate {
        private String name;
        private Long books;
    }

    /** Existing tag usable by the library (library-scoped or global), with normalized name and aliases. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExistingTag {
        private UUID id;
        private String name;
        private String normalizedName;
        private List<String> aliases;
        private String category;
    }
}
