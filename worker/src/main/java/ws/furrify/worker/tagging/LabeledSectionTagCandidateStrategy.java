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

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Extracts tags (or exclusions) from labeled sections. Candidates are kept even when unmatched by an existing tag.
 * <p>
 * Examples:
 * <ul>
 *     <li>Matches: {@code Tags: fantasy, mystery}, {@code Warnings - cliffhanger, tragedy}, or {@code Tags:} followed by bullet lines</li>
 *     <li>Excludes: {@code No: tragedy}, {@code Excludes: cliffhanger}, or negated items like {@code Tags: no tragedy}</li>
 * </ul>
 */
@Component
@Order(1)
final class LabeledSectionTagCandidateStrategy implements TagCandidateStrategy {

    private static final int MAX_SECTION_LINES = 40;
    private static final int MAX_ITEM_WORDS = 5;

    private final Pattern labelLine;
    private final Set<String> negativeLabels;

    LabeledSectionTagCandidateStrategy(DescriptionTagExtractorSettings settings) {
        this.negativeLabels = settings.negativeSectionLabels();
        String alternatives = Stream.concat(
                        settings.sectionLabels().stream(),
                        settings.negativeSectionLabels().stream())
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(label -> Pattern.quote(label).replace(" ", "\\E\\s+\\Q").replace("'", "\\E['\u2019]?\\Q"))
                .collect(Collectors.joining("|"));
        // One or more labels (e.g. "Tags/Warnings"), each allowing a trailing "s".
        String label = "(?:" + alternatives + ")s?";
        String labelChain = label + "(?:(?:\\s*[/&+]\\s*|\\s+(?:and\\s+)?)" + label + ")*";
        // Matches optional bullet/bracket, label chain, and ":", " - ", or end of line.
        this.labelLine = Pattern.compile(
                "^(?:[-*\u2022]\\s*)?[\\[(]?\\s*(" + labelChain + ")\\s*[\\])]?\\s*([:\uff1a]|\\s[-\u2013\u2014](?=\\s)|$)\\s*(.*)$",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    @Override
    public String name() {
        return "labeled";
    }

    @Override
    public double confidence() {
        return 0.9;
    }

    @Override
    public boolean keepIfUnmatched() {
        return true;
    }

    @Override
    public void collectCandidates(List<String> lines, TagCandidateFindings findings) {
        int i = 0;
        while (i < lines.size()) {
            Matcher matcher = labelLine.matcher(lines.get(i));
            if (!matcher.matches()) {
                i++;
                continue;
            }
            boolean negative = endsWithNegativeLabel(TagNegations.normalizeLabel(matcher.group(1)));
            // A bare label (no colon or dash) may be prose, so only accept a list on following lines.
            boolean bare = matcher.group(2).isEmpty();
            String rest = TagListParser.extractFirstSentence(matcher.group(3).strip()).strip();
            if (!rest.isEmpty()) {
                recordIfListLine(rest, negative, findings);
            }
            // Continue into bullets after an inline list, or list lines after a bare label.
            int j = i + 1;
            if (rest.isEmpty() && j < lines.size() && lines.get(j).isEmpty()) {
                j++; // Allow one blank line between a label and its list.
            }
            while (j < lines.size() && j <= i + MAX_SECTION_LINES) {
                String next = lines.get(j);
                if (next.isEmpty() || labelLine.matcher(next).matches()) {
                    break;
                }
                if (!rest.isEmpty() && !TagListParser.isBulletLine(next)) {
                    break;
                }
                if (bare && !TagListParser.isBulletLine(next) && TagListParser.splitItems(next).size() < 2) {
                    break;
                }
                if (!recordIfListLine(next, negative, findings)) {
                    break;
                }
                j++;
            }
            i = j;
        }
    }

    // In chained labels, the last label decides (e.g. "Warning does not contain:" is negative).
    private boolean endsWithNegativeLabel(String normalizedLabelChain) {
        return negativeLabels.stream().anyMatch(negative ->
                normalizedLabelChain.matches("(?:.*[\\s/&+])?" + Pattern.quote(negative) + "s?"));
    }

    private boolean recordIfListLine(String line, boolean negative, TagCandidateFindings findings) {
        List<String> items = TagListParser.splitItems(line);
        List<String> tags = items.stream().filter(item -> TagListParser.looksLikeTag(item, MAX_ITEM_WORDS)).toList();
        if (tags.isEmpty() || tags.size() * 2 < items.size()) {
            return false;
        }
        for (String tag : tags) {
            if (negative) {
                findings.excludeCandidate(tag);
            } else if (TagNegations.isNegated(tag)) {
                findings.excludeCandidate(TagNegations.stripNegation(tag));
            } else {
                findings.addCandidate(tag, this);
            }
        }
        return true;
    }
}
