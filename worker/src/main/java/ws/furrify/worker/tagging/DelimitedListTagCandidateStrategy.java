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
package ws.furrify.worker.tagging;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Extracts unlabeled lines with at least 3 short delimited items (max 4 words each, average at most 2.5 words).
 * Kept only when matching an existing tag because these lines are heuristic guesses.
 * <p>
 * Examples:
 * <ul>
 *     <li>Matches: {@code fantasy, mystery, sci-fi} or {@code comedy | drama | adventure}</li>
 *     <li>Ignored: {@code fantasy, mystery} (fewer than 3 items) or {@code Hi, everyone}</li>
 * </ul>
 */
@Component
@Order(4)
final class DelimitedListTagCandidateStrategy implements TagCandidateStrategy {

    private static final int MIN_ITEMS = 3;
    private static final int MAX_ITEM_WORDS = 4;
    private static final double MAX_AVERAGE_WORDS = 2.5;

    @Override
    public String name() {
        return "list";
    }

    @Override
    public double confidence() {
        return 0.4;
    }

    @Override
    public boolean keepIfUnmatched() {
        return false;
    }

    @Override
    public void collectCandidates(List<String> lines, TagCandidateFindings findings) {
        for (String line : lines) {
            if (line.isEmpty()) {
                continue;
            }
            List<String> items = TagListParser.splitItems(line);
            if (items.size() < MIN_ITEMS) {
                continue;
            }
            int words = 0;
            boolean allTags = true;
            for (String item : items) {
                if (!TagListParser.looksLikeTag(item, MAX_ITEM_WORDS)) {
                    allTags = false;
                    break;
                }
                words += TagListParser.wordCount(item);
            }
            if (!allTags || (double) words / items.size() > MAX_AVERAGE_WORDS) {
                continue;
            }
            for (String item : items) {
                findings.addCandidate(item, this);
            }
        }
    }
}
