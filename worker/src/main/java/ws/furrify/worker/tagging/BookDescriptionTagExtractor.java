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

import ws.furrify.core.utils.HtmlToLinesConverter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Rule-based extractor that pulls normalized, deduplicated tag candidates from HTML book descriptions
 * while honoring exclusions (e.g. "No: tragedy").
 */
public final class BookDescriptionTagExtractor {

    /** Labels that introduce a tag list; a trailing "s" is matched automatically. */
    public static final Set<String> DEFAULT_LABELS = Set.of(
            "tag", "tagged", "additional tag", "warning", "content warning", "trigger warning", "tw", "cw",
            "contain", "content", "kink", "fetish", "theme", "genre", "category", "include", "feature",
            "rating", "species");

    /** Labels that introduce excluded tags (e.g. "No:", "Excludes:"). */
    public static final Set<String> DEFAULT_NEGATIVE_LABELS = Set.of(
            "no", "exclude", "excluded", "not included", "does not contain", "doesn't contain",
            "will not contain", "won't contain", "without", "limit", "hard limit");

    /** Common non-tag placeholders ignored during extraction. */
    public static final Set<String> DEFAULT_IGNORED = Set.of(
            "etc", "etc etc", "and more", "more", "many more", "lots more", "others", "and others", "other",
            "misc", "various", "and", "or", "the", "tba", "tbd", "none", "n a", "na", "yes", "maybe", "spoiler",
            "spoilers", "see below", "see above", "read below", "wip");

    public static final int MAX_CANDIDATES = 150;

    private final List<TagCandidateStrategy> candidateStrategies;
    private final Set<String> ignoredTagNames;

    public BookDescriptionTagExtractor() {
        this(DEFAULT_LABELS, DEFAULT_NEGATIVE_LABELS, DEFAULT_IGNORED);
    }

    public BookDescriptionTagExtractor(Collection<String> sectionLabels,
                                       Collection<String> negativeSectionLabels,
                                       Collection<String> ignoredTagNames) {
        Set<String> normalizedSectionLabels = normalizeLabelKeys(sectionLabels);
        Set<String> normalizedNegativeLabels = normalizeLabelKeys(negativeSectionLabels);
        this.candidateStrategies = List.of(
                new LabeledSectionTagCandidateStrategy(normalizedSectionLabels, normalizedNegativeLabels),
                new HashtagTagCandidateStrategy(),
                new BracketTagCandidateStrategy(),
                new DelimitedListTagCandidateStrategy());
        // Ignore labels so "Tags - a, b" never emits "tags" as a candidate.
        Set<String> allIgnoredTagNames = normalizeLabelKeys(ignoredTagNames);
        for (String normalizedLabel : normalizedSectionLabels) {
            allIgnoredTagNames.add(normalizedLabel);
            allIgnoredTagNames.add(normalizedLabel + "s");
        }
        this.ignoredTagNames = allIgnoredTagNames;
    }

    public List<TagCandidate> extract(String descriptionHtml, String shortDescriptionHtml) {
        List<String> combinedDescriptionLines = new ArrayList<>(HtmlToLinesConverter.toLines(descriptionHtml));
        List<String> shortDescriptionLines = HtmlToLinesConverter.toLines(shortDescriptionHtml);
        if (!combinedDescriptionLines.isEmpty() && !shortDescriptionLines.isEmpty()) {
            // Blank line keeps a label section in the main description from spilling into the short description.
            combinedDescriptionLines.add("");
        }
        combinedDescriptionLines.addAll(shortDescriptionLines);
        return extractCandidatesFromLines(combinedDescriptionLines);
    }

    List<TagCandidate> extractCandidatesFromLines(List<String> descriptionLines) {
        TagCandidateFindings collectedFindings = new TagCandidateFindings(ignoredTagNames);
        for (TagCandidateStrategy candidateStrategy : candidateStrategies) {
            candidateStrategy.collectCandidates(descriptionLines, collectedFindings);
        }
        return collectedFindings.getAcceptedCandidates(MAX_CANDIDATES);
    }

    private static Set<String> normalizeLabelKeys(Collection<String> rawValues) {
        return rawValues.stream()
                .filter(rawValue -> rawValue != null && !rawValue.isBlank())
                .map(TagNegations::normalizeLabel)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
