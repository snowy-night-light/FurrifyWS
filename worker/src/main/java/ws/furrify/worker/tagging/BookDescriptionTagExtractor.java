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

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import ws.furrify.core.utils.HtmlToLinesConverter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Rule-based extractor that pulls normalized, deduplicated tag candidates from HTML book descriptions
 * while honoring exclusions (e.g. "No: tragedy").
 */
@Component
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
        this(DescriptionTagExtractorSettings.defaults());
    }

    public BookDescriptionTagExtractor(Collection<String> sectionLabels,
                                       Collection<String> negativeSectionLabels,
                                       Collection<String> ignoredTagNames) {
        this(DescriptionTagExtractorSettings.of(sectionLabels, negativeSectionLabels, ignoredTagNames));
    }

    private BookDescriptionTagExtractor(DescriptionTagExtractorSettings settings) {
        this(List.of(
                new LabeledSectionTagCandidateStrategy(settings),
                new HashtagTagCandidateStrategy(),
                new BracketTagCandidateStrategy(),
                new DelimitedListTagCandidateStrategy()), settings);
    }

    @Autowired
    BookDescriptionTagExtractor(List<TagCandidateStrategy> candidateStrategies, DescriptionTagExtractorSettings settings) {
        this.candidateStrategies = List.copyOf(candidateStrategies);
        this.ignoredTagNames = settings.ignoredTagNames();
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
}
