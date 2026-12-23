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

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Helpers for recognizing negated tag items and normalizing section labels. */
final class TagNegations {

    private static final Pattern NEGATED_ITEM = Pattern.compile(
            "(?i)^(?:no|not|without|zero|never|nothing|minus)\\s+|^(?:if\\s+you\\s+)?don'?t\\s+like\\b|^(?:does\\s+not|doesn'?t|won'?t|will\\s+not)\\s+(?:contain|include|have)\\b");

    private TagNegations() {
    }

    static boolean isNegated(String item) {
        return NEGATED_ITEM.matcher(item.strip()).find();
    }

    static boolean isNegativeLabel(String normalizedLabel, Set<String> negativeLabels) {
        return negativeLabels.contains(normalizedLabel);
    }

    // Normalizes case, whitespace, and curly apostrophes for label matching.
    static String normalizeLabel(String label) {
        return label.strip().toLowerCase().replaceAll("\\s+", " ").replace('\u2019', '\'');
    }

    static String stripNegation(String item) {
        return NEGATED_ITEM.matcher(item.strip()).replaceFirst("").strip();
    }

    static List<String> removeNegatedItems(List<String> items) {
        return items.stream().filter(item -> !isNegated(item)).collect(java.util.stream.Collectors.toList());
    }
}
