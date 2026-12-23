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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts short bracketed markers (2–40 chars, up to 3 words).
 * Kept only when matching an existing tag since brackets often hold asides.
 * <p>
 * Example: {@code [Sci-Fi]}, {@code (Draft)}, or {@code [Time Travel]} -> {@code Sci-Fi}, {@code Draft}, {@code Time Travel}.
 */
@Component
@Order(3)
final class BracketTagCandidateStrategy implements TagCandidateStrategy {

    private static final int MAX_WORDS = 3;
    private static final Pattern BRACKETED = Pattern.compile("[\\[(]([^\\[\\]()]{2,40})[\\])]");

    @Override
    public String name() {
        return "bracket";
    }

    @Override
    public double confidence() {
        return 0.5;
    }

    @Override
    public boolean keepIfUnmatched() {
        return false;
    }

    @Override
    public void collectCandidates(List<String> lines, TagCandidateFindings findings) {
        for (String line : lines) {
            Matcher matcher = BRACKETED.matcher(line);
            while (matcher.find()) {
                String inside = TagListParser.trimEdgePunctuation(matcher.group(1));
                if (TagListParser.looksLikeTag(inside, MAX_WORDS)) {
                    findings.addCandidate(inside, this);
                }
            }
        }
    }
}
