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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Turns LLM judgements on a candidate's shortlist into a single {@link TagDedupeDecision}, with guardrails:
 * <ol>
 *     <li>Pairs with different numbers or pairing sizes are skipped.</li>
 *     <li>ALIAS where one name adds words to the other becomes IMPLIES (or is dropped if the candidate is shorter).</li>
 *     <li>IMPLIES where the candidate is plainly broader than the tag is dropped.</li>
 *     <li>Auto-apply ALIAS requires {@code autoApplyConfidence} in both name orders (unless >= {@link #FULLY_SURE}).</li>
 *     <li>Auto-apply IMPLIES requires {@code autoApplyConfidence} and more words than the target tag.</li>
 * </ol>
 */
public final class TagDedupeDecider {

    /** Confidence threshold where an ALIAS auto-applies without checking the reversed order. */
    static final double FULLY_SURE = 0.99;
    /** Minimum similarity score for a picked tag suggestion (filters out weak matches). */
    static final double MIN_SUGGESTED_CLOSENESS = 0.7;

    private final TagMatchJudge judge;
    private final int maxQuestions;
    private final double autoApplyConfidence;

    public TagDedupeDecider(TagMatchJudge judge, int maxQuestions, double autoApplyConfidence) {
        this.judge = judge;
        this.maxQuestions = maxQuestions;
        this.autoApplyConfidence = autoApplyConfidence;
    }

    /** @throws LlmUnavailableException if the LLM call fails. */
    public TagDedupeDecision decide(DescriptionTagCandidate candidate, List<TagShortlistEntry> shortlist) {
        if (shortlist.isEmpty()) {
            return TagDedupeDecision.noMatch(candidate, "no existing tag is spelled or means alike");
        }
        for (TagShortlistEntry entry : shortlist) {
            if (TagNameSimilarity.hasSameCanonicalSpelling(candidate.name(), entry.matchedName())) {
                return new TagDedupeDecision(candidate.name(), candidate.books(), entry.tag().id(), TagDedupeDecision.VERDICT_ALIAS, 1.0,
                        "the same name written differently (spacing, plural or order)", true);
            }
        }
        TagDedupeDecision implies = null;
        int asked = 0;
        for (TagShortlistEntry entry : shortlist) {
            if (asked >= maxQuestions) {
                break;
            }
            if (TagNameSimilarity.numbersDiffer(candidate.name(), entry.matchedName())
                    || TagNameSimilarity.pairingSizesDiffer(candidate.name(), entry.matchedName())) {
                continue;
            }
            asked++;
            TagMatchJudgement answer = judge.judge(candidate, entry, false);
            TagMatchVerdict verdict = answer.verdict();
            String reason = answer.reason();

            if (verdict == TagMatchVerdict.ALIAS) {
                int longer = TagNameSimilarity.compareWordContainment(candidate.name(), entry.matchedName());
                if (longer > 0) {
                    verdict = TagMatchVerdict.IMPLIES;
                    reason = reason + " (one name only adds words to the other: a kind of it, not the same)";
                } else if (longer < 0) {
                    verdict = TagMatchVerdict.RELATED;
                }
            }

            if (verdict == TagMatchVerdict.IMPLIES && isBroaderThan(candidate.name(), entry.matchedName())) {
                verdict = TagMatchVerdict.RELATED;
            }

            if (verdict == TagMatchVerdict.ALIAS) {
                boolean auto = false;
                if (answer.confidence() >= FULLY_SURE) {
                    // Small models often flip a near-certain verdict when the order is swapped.
                    auto = true;
                } else if (answer.confidence() >= autoApplyConfidence) {
                    TagMatchJudgement again = judge.judge(candidate, entry, true);
                    auto = again.verdict() == TagMatchVerdict.ALIAS && again.confidence() >= autoApplyConfidence;
                    if (!auto) {
                        reason = reason + " (asked the other way round, it said " + again.verdict().name().toLowerCase() + ")";
                    }
                }
                return new TagDedupeDecision(candidate.name(), candidate.books(), entry.tag().id(), TagDedupeDecision.VERDICT_ALIAS,
                        answer.confidence(), reason, auto);
            }
            if (verdict == TagMatchVerdict.IMPLIES && (implies == null || answer.confidence() > implies.confidence())) {
                // Only auto-apply IMPLIES when the candidate has more words; equal/shorter pairs are often synonyms or abbreviations.
                boolean auto = answer.confidence() >= autoApplyConfidence
                        && wordCount(candidate.name()) > wordCount(entry.matchedName());
                implies = new TagDedupeDecision(candidate.name(), candidate.books(), entry.tag().id(), TagDedupeDecision.VERDICT_IMPLIES,
                        answer.confidence(), reason, auto);
            }
        }
        return implies != null ? implies : TagDedupeDecision.noMatch(candidate, "the closest tags are not the same tag");
    }

    /** True when {@code tag} adds prefix words before {@code name} (suffix additions like "sherlock holmes" may be full names). */
    static boolean isBroaderThan(String name, String tag) {
        return TagNameSimilarity.compareWordContainment(name, tag) < 0 && TagNameSimilarity.hasSameCanonicalSpelling(lastWord(name), lastWord(tag))
                || tag.length() > name.length() && tag.endsWith(name);
    }

    private static String lastWord(String name) {
        return name.substring(name.lastIndexOf(' ') + 1);
    }

    static int wordCount(String name) {
        return name.trim().split("\\s+").length;
    }

    /**
     * Decides for {@code original} using its cleaned tag names. Multi-tag candidates become IMPLIES if at least one tag
     * already exists. Auto-apply requires {@code cleaned.sure()} and no uncertain missing tags.
     */
    public TagDedupeDecision decide(DescriptionTagCandidate original, CleanedTagNames cleaned, Function<String, List<TagShortlistEntry>> shortlistOf) {
        if (cleaned.names().isEmpty()) {
            return TagDedupeDecision.noMatch(original, "it names no tag");
        }
        if (cleaned.names().size() > 1) {
            return decideMultipleTags(original, cleaned, shortlistOf);
        }
        String name = cleaned.names().getFirst();
        TagDedupeDecision decision = decide(new DescriptionTagCandidate(name, original.books()), shortlistOf.apply(name));
        if (name.equals(original.name())) {
            return decision;
        }
        return new TagDedupeDecision(original.name(), original.books(), decision.tagId(), decision.verdict(), decision.confidence(),
                "read as \"" + name + "\": " + decision.reason(), decision.autoApply() && cleaned.sure(), name, List.of());
    }

    /** Turns a {@link TagPicker} choice into a review-only suggestion if it passes similarity checks and the judge agrees. */
    public TagDedupeDecision suggest(DescriptionTagCandidate original, String name, TagShortlistEntry picked, TagDedupeDecision noMatch) {
        int addedWords = TagNameSimilarity.compareWordContainment(name, picked.matchedName());
        boolean oneWord = wordCount(name) == 1;
        if (picked.score() < MIN_SUGGESTED_CLOSENESS || addedWords < 0 || addedWords > 0 && !oneWord) {
            return noMatch;
        }
        TagMatchJudgement answer = judge.judge(new DescriptionTagCandidate(name, original.books()), picked, false);
        if (answer.verdict() != TagMatchVerdict.ALIAS && !(oneWord && answer.verdict() == TagMatchVerdict.IMPLIES)) {
            return noMatch;
        }
        return new TagDedupeDecision(original.name(), original.books(), picked.tag().id(), answer.verdict().name(), answer.confidence(),
                answer.reason(), false, name.equals(original.name()) ? null : name, List.of());
    }

    private TagDedupeDecision decideMultipleTags(DescriptionTagCandidate original, CleanedTagNames cleaned, Function<String, List<TagShortlistEntry>> shortlistOf) {
        Map<UUID, String> existing = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        boolean mayExist = false;
        for (String name : cleaned.names()) {
            List<TagShortlistEntry> shortlist = shortlistOf.apply(name);
            TagDedupeDecision same = decide(new DescriptionTagCandidate(name, original.books()), shortlist);
            if (TagDedupeDecision.VERDICT_ALIAS.equals(same.verdict()) && same.autoApply()) {
                shortlist.stream().map(TagShortlistEntry::tag).filter(tag -> tag.id().equals(same.tagId())).findFirst()
                        .ifPresent(tag -> existing.putIfAbsent(tag.id(), tag.normalizedName()));
            } else {
                missing.add(name);
                mayExist |= TagDedupeDecision.VERDICT_ALIAS.equals(same.verdict());
            }
        }
        if (existing.isEmpty()) {
            return TagDedupeDecision.noMatch(original, "none of its tags exists: " + String.join(", ", cleaned.names()));
        }
        UUID first = existing.keySet().iterator().next();
        List<String> others = new ArrayList<>(existing.values().stream().skip(1).toList());
        others.addAll(missing);
        return new TagDedupeDecision(original.name(), original.books(), first, TagDedupeDecision.VERDICT_IMPLIES, 1.0,
                "names several tags: " + String.join(", ", cleaned.names()), cleaned.sure() && !mayExist,
                TagNameCleaner.trimSurroundingWords(original.name(), cleaned.names()), List.copyOf(others));
    }
}
