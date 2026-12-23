/*
 * furrify-worker-service - Furrify Workspace Project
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
package ws.furrify.worker.dedupe;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Deduplication decision for a single description tag candidate:
 * - {@code verdict}: ALIAS, IMPLIES, or NO_MATCH ({@code tagId} is null for NO_MATCH)
 * - {@code autoApply}: true if confident enough to apply without review
 * - {@code suggestedName}: cleaned tag name (or null if unchanged/none)
 * - {@code otherTagNames}: additional tags for multi-tag candidates (verdict is IMPLIES)
 * - {@code otherTagCategories}: categories for new tags in {@code otherTagNames}
 * - {@code suggestedCategory}: category for a new target tag if it does not exist yet
 */
public record TagDedupeDecision(String candidateName, long books, UUID tagId, String verdict, double confidence,
                                String reason, boolean autoApply, String suggestedName, List<String> otherTagNames, Map<String, String> otherTagCategories, String suggestedCategory) {

    public static final String VERDICT_ALIAS = "ALIAS";
    public static final String VERDICT_IMPLIES = "IMPLIES";
    public static final String VERDICT_NO_MATCH = "NO_MATCH";

    public TagDedupeDecision(String candidateName, long books, UUID tagId, String verdict, double confidence,
                             String reason, boolean autoApply, String suggestedName, List<String> otherTagNames) {
        this(candidateName, books, tagId, verdict, confidence, reason, autoApply, suggestedName, otherTagNames, Map.of(), null);
    }

    public TagDedupeDecision(String candidateName, long books, UUID tagId, String verdict, double confidence, String reason, boolean autoApply) {
        this(candidateName, books, tagId, verdict, confidence, reason, autoApply, null, List.of());
    }

    public TagDedupeDecision withOtherTagCategories(Map<String, String> categories) {
        return new TagDedupeDecision(candidateName, books, tagId, verdict, confidence, reason, autoApply, suggestedName, otherTagNames, categories, suggestedCategory);
    }

    public static TagDedupeDecision noMatch(DescriptionTagCandidate candidate, String reason) {
        return new TagDedupeDecision(candidate.name(), candidate.books(), null, VERDICT_NO_MATCH, 0, reason, false);
    }
}
