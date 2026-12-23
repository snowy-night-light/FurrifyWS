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

import ws.furrify.core.utils.TagNameNormalizer;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Collects normalized tag candidates and excluded names while scanning one book description.
 * Excluded names are dropped at the end regardless of which strategy found them.
 */
final class TagCandidateFindings {

    private static final Pattern CAMEL_CASE_BOUNDARY = Pattern.compile("(?<=\\p{Ll})(?=\\p{Lu})");
    // Matches 4+ digit numbers or 6+ char hex-like IDs (e.g. "rg 7842", "265daf").
    private static final Pattern NUMBER_OR_HEX_CODE = Pattern.compile(
            "(?:^| )(?:\\d{4,}|(?=[0-9a-f]*\\d)(?=[0-9a-f]*[a-f])[0-9a-f]{6,})(?: |$)");
    // Short slash-separated codes split off as standalone tags when next to other words, skipping abbreviations like "w/o".
    private static final Set<String> PAIRING_SIDES = Set.of("m", "f", "t", "x", "h", "nb");

    private final Map<String, TagCandidate> candidatesByName = new LinkedHashMap<>();
    private final Set<String> excludedNormalizedNames = new HashSet<>();
    private final Set<String> ignoredNormalizedNames;

    TagCandidateFindings(Set<String> ignoredNormalizedNames) {
        this.ignoredNormalizedNames = ignoredNormalizedNames;
    }

    /**
     * Normalizes {@code rawText} (splitting single-word camelCase first) and records valid candidates.
     * Skips blank, negated, code-like, and ignored names; splits off a leading or trailing pairing
     * code into its own candidate; and merges duplicate names via {@link TagCandidate#merge}.
     */
    void addCandidate(String rawText, TagCandidateStrategy strategy) {
        if (rawText == null || TagNegations.isNegated(rawText)) {
            return;
        }
        String normalizedName = TagNameNormalizer.normalize(splitSingleWordCamelCase(rawText));
        if (normalizedName == null) {
            return;
        }
        for (String candidateName : splitEdgePairingCode(normalizedName)) {
            if (isValidCandidateName(candidateName)) {
                TagCandidate candidate = new TagCandidate(
                        candidateName, rawText, strategy.name(), strategy.confidence(), strategy.keepIfUnmatched());
                candidatesByName.merge(candidateName, candidate, TagCandidate::merge);
            }
        }
    }

    /**
     * If a multi-word name starts or ends with a recognized slash code (tokens only from
     * {@link #PAIRING_SIDES}), returns the code and the remaining words as two separate names.
     * Example: {@code "m/f mystery"} -> {@code ["m/f", "mystery"]}; {@code "mystery m/f"} -> {@code ["mystery", "m/f"]}.
     * Otherwise returns the name as-is (e.g. {@code "w/o plot"} stays unchanged).
     */
    static List<String> splitEdgePairingCode(String normalizedName) {
        String[] words = normalizedName.split(" ");
        if (words.length > 1 && isPairingCode(words[0])) {
            return List.of(words[0], String.join(" ", Arrays.copyOfRange(words, 1, words.length)));
        }
        if (words.length > 1 && isPairingCode(words[words.length - 1])) {
            return List.of(String.join(" ", Arrays.copyOfRange(words, 0, words.length - 1)), words[words.length - 1]);
        }
        return List.of(normalizedName);
    }

    private static boolean isPairingCode(String word) {
        return word.indexOf('/') > 0 && Arrays.stream(word.split("/")).allMatch(PAIRING_SIDES::contains);
    }

    /**
     * Marks {@code rawText} as excluded after camelCase splitting and normalization.
     * Excluded names are always removed by {@link #getAcceptedCandidates(int)}, even if added by another strategy.
     */
    void excludeCandidate(String rawText) {
        String normalizedName = TagNameNormalizer.normalize(splitSingleWordCamelCase(rawText));
        if (normalizedName != null) {
            excludedNormalizedNames.add(normalizedName);
        }
    }

    /**
     * Inserts spaces at lowercase-to-uppercase boundaries when {@code rawText} has no whitespace
     * (e.g. {@code "TimeTravel"} -> {@code "Time Travel"}). Multi-word text is returned trimmed unchanged.
     */
    static String splitSingleWordCamelCase(String rawText) {
        String trimmed = rawText.strip();
        if (trimmed.chars().anyMatch(Character::isWhitespace)) {
            return trimmed;
        }
        return CAMEL_CASE_BOUNDARY.matcher(trimmed).replaceAll(" ");
    }

    /**
     * Returns true when {@code normalizedName} is at least 2 characters, not digits/spaces only,
     * contains no long numeric or hex-like code, and is not in {@code ignoredNormalizedNames}.
     */
    private boolean isValidCandidateName(String normalizedName) {
        return normalizedName != null
                && normalizedName.length() >= 2
                && !normalizedName.chars().allMatch(character -> Character.isDigit(character) || character == ' ')
                && !NUMBER_OR_HEX_CODE.matcher(normalizedName).find()
                && !ignoredNormalizedNames.contains(normalizedName);
    }

    /**
     * Returns up to {@code maxCandidates} collected candidates in discovery order,
     * omitting any whose normalized name was excluded.
     */
    List<TagCandidate> getAcceptedCandidates(int maxCandidates) {
        List<TagCandidate> acceptedCandidates = new ArrayList<>();
        for (TagCandidate candidate : candidatesByName.values()) {
            if (!excludedNormalizedNames.contains(candidate.getName())) {
                acceptedCandidates.add(candidate);
                if (acceptedCandidates.size() >= maxCandidates) {
                    break;
                }
            }
        }
        return acceptedCandidates;
    }
}
