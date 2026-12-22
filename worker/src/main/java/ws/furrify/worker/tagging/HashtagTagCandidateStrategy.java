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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts hashtags from description lines. Candidates are kept even when unmatched by an existing tag.
 * <p>
 * Examples:
 * <ul>
 *     <li>Matches: {@code #fantasy}, {@code #time-travel}, {@code #sci_fi}</li>
 *     <li>Ignored: {@code #2023} (no letters), {@code foo#bar}, or URL fragments like {@code /#top}</li>
 * </ul>
 */
final class HashtagTagCandidateStrategy implements TagCandidateStrategy {

    static final String NAME = "hashtag";
    private static final double CONFIDENCE = 0.8;

    // Matches #tags not preceded by word chars, &, #, or /.
    private static final Pattern HASHTAG = Pattern.compile("(?<![\\p{L}\\p{N}_&#/])#([\\p{L}\\p{N}_][\\p{L}\\p{N}_\\-]{0,63})");

    @Override
    public void collectCandidates(List<String> lines, TagCandidateFindings findings) {
        for (String line : lines) {
            Matcher matcher = HASHTAG.matcher(line);
            while (matcher.find()) {
                String tag = matcher.group(1);
                if (tag.chars().noneMatch(Character::isLetter)) {
                    continue; // Skip numeric-only tags like #2023.
                }
                findings.addCandidate(tag, NAME, CONFIDENCE, true);
            }
        }
    }
}
