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

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/** Immutable, normalized label and ignore sets shared by {@link BookDescriptionTagExtractor} and its strategies. */
public record DescriptionTagExtractorSettings(
        Set<String> sectionLabels,
        Set<String> negativeSectionLabels,
        Set<String> ignoredTagNames) {

    public DescriptionTagExtractorSettings {
        sectionLabels = Set.copyOf(sectionLabels);
        negativeSectionLabels = Set.copyOf(negativeSectionLabels);
        ignoredTagNames = Set.copyOf(ignoredTagNames);
    }

    public static DescriptionTagExtractorSettings of(Collection<String> sectionLabels,
                                                     Collection<String> negativeSectionLabels,
                                                     Collection<String> ignoredTagNames) {
        Set<String> normalizedSectionLabels = normalizeLabelKeys(sectionLabels);
        Set<String> normalizedNegativeLabels = normalizeLabelKeys(negativeSectionLabels);
        Set<String> allIgnoredTagNames = normalizeLabelKeys(ignoredTagNames);
        for (String normalizedLabel : normalizedSectionLabels) {
            allIgnoredTagNames.add(normalizedLabel);
            allIgnoredTagNames.add(normalizedLabel + "s");
        }
        return new DescriptionTagExtractorSettings(normalizedSectionLabels, normalizedNegativeLabels, allIgnoredTagNames);
    }

    public static DescriptionTagExtractorSettings defaults() {
        return of(
                BookDescriptionTagExtractor.DEFAULT_LABELS,
                BookDescriptionTagExtractor.DEFAULT_NEGATIVE_LABELS,
                BookDescriptionTagExtractor.DEFAULT_IGNORED);
    }

    private static Set<String> normalizeLabelKeys(Collection<String> rawValues) {
        return rawValues.stream()
                .filter(rawValue -> rawValue != null && !rawValue.isBlank())
                .map(TagNegations::normalizeLabel)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
