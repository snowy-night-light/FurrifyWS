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

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TagDedupeDeciderTest {

    private static TagShortlistEntry entry(String name) {
        return new TagShortlistEntry(new ExistingTag(UUID.randomUUID(), name, name, List.of(), null), name, 0.9, -1);
    }

    /** Stub judge that records {@code swapped} flags and returns fixed answers. */
    private static final class FakeJudge implements TagMatchJudge {
        final List<Boolean> asked = new ArrayList<>();
        final TagMatchJudgement answer;
        final TagMatchJudgement swappedAnswer;

        FakeJudge(TagMatchJudgement answer, TagMatchJudgement swappedAnswer) {
            this.answer = answer;
            this.swappedAnswer = swappedAnswer;
        }

        @Override
        public TagMatchJudgement judge(DescriptionTagCandidate candidate, TagShortlistEntry entry, boolean swapped) {
            asked.add(swapped);
            return swapped ? swappedAnswer : answer;
        }
    }

    @Test
    void sureAliasAskedBothWaysIsApplied() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.95, "synonym"), new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.93, "synonym"));
        TagShortlistEntry adventure = entry("adventure");

        TagDedupeDecision decision = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("journey", 12), List.of(adventure));

        assertEquals("ALIAS", decision.verdict());
        assertEquals(adventure.tag().id(), decision.tagId());
        assertTrue(decision.autoApply());
        assertEquals(List.of(false, true), judge.asked);
    }

    @Test
    void aliasThatChangesItsMindGoesToReview() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.95, "same"), new TagMatchJudgement(TagMatchVerdict.RELATED, 0.7, "not quite"));

        TagDedupeDecision decision = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("cabin", 2), List.of(entry("cottage")));

        assertEquals("ALIAS", decision.verdict());
        assertFalse(decision.autoApply());
    }

    @Test
    void unsureAliasIsNotAskedTwiceAndGoesToReview() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.6, "maybe"), null);

        TagDedupeDecision decision = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("cabin", 2), List.of(entry("cottage")));

        assertFalse(decision.autoApply());
        assertEquals(List.of(false), judge.asked);
    }

    @Test
    void addedWordsTurnAnAliasIntoImplies() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.99, "same"), new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.99, "same"));

        TagDedupeDecision narrower = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("light rain", 5), List.of(entry("rain")));
        TagDedupeDecision broader = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("adventure", 5), List.of(entry("dark adventure")));

        assertEquals("IMPLIES", narrower.verdict());
        assertTrue(narrower.autoApply(), "a sure variant of the tag points to it, so a search for rain finds it");
        assertEquals("NO_MATCH", broader.verdict());
    }

    @Test
    void narrowerVariantsAreAutoAppliedWhenSure() {
        FakeJudge sure = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.IMPLIES, 0.95, "a kind of rain"), null);
        TagDedupeDecision little = new TagDedupeDecider(sure, 3, 0.9).decide(new DescriptionTagCandidate("light rain", 5), List.of(entry("rain")));
        assertEquals("IMPLIES", little.verdict());
        assertTrue(little.autoApply());

        FakeJudge unsure = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.IMPLIES, 0.7, "maybe a kind of rain"), null);
        assertFalse(new TagDedupeDecider(unsure, 3, 0.9).decide(new DescriptionTagCandidate("heavy rain", 5), List.of(entry("rain"))).autoApply());
    }

    @Test
    void aBroaderNameIsNeverAKindOfItsNarrowerTag() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.IMPLIES, 0.95, "a kind of it"), null);
        TagDedupeDecider decider = new TagDedupeDecider(judge, 3, 0.9);

        assertEquals("NO_MATCH", decider.decide(new DescriptionTagCandidate("wind", 5), List.of(entry("strong wind"))).verdict());
        assertEquals("NO_MATCH", decider.decide(new DescriptionTagCandidate("winds", 5), List.of(entry("strong wind"))).verdict());
        assertEquals("IMPLIES", decider.decide(new DescriptionTagCandidate("sherlock", 5), List.of(entry("sherlock holmes"))).verdict(),
                "a name cut short may be the same tag: a person decides");
    }

    @Test
    void narrowerKindWithoutMoreWordsWaitsForReview() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.IMPLIES, 0.95, "a kind of it"), null);
        TagDedupeDecider decider = new TagDedupeDecider(judge, 3, 0.9);

        TagDedupeDecision sameLength = decider.decide(new DescriptionTagCandidate("journey", 5), List.of(entry("adventure")));
        assertEquals("IMPLIES", sameLength.verdict());
        assertFalse(sameLength.autoApply(), "one word against one word is more often the same tag");
        assertFalse(decider.decide(new DescriptionTagCandidate("sherlock", 5), List.of(entry("sherlock holmes"))).autoApply(),
                "a shorter name is never the narrower one");
        assertTrue(decider.decide(new DescriptionTagCandidate("space adventure", 5), List.of(entry("adventure"))).autoApply());
    }

    @Test
    void aFullySureAliasIsAppliedWithoutAskingTheOtherWayRound() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.ALIAS, 1.0, "the same"), null);

        TagDedupeDecision decision = new TagDedupeDecider(judge, 3, 0.8).decide(new DescriptionTagCandidate("word play", 5), List.of(entry("card play")));

        assertTrue(decision.autoApply());
    }

    @Test
    void aNameWrittenDifferentlyIsAppliedWithoutAsking() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.DIFFERENT, 1.0, "must not be asked"), null);

        TagDedupeDecision decision = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("book clubs", 5), List.of(entry("bookclub")));

        assertEquals("ALIAS", decision.verdict());
        assertTrue(decision.autoApply());
    }

    @Test
    void relatedTagsAreNoMatch() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.RELATED, 0.95, "one can lead to the other"), null);

        TagDedupeDecision decision = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("thunder", 5), List.of(entry("rain")));

        assertEquals("NO_MATCH", decision.verdict());
    }

    @Test
    void differentNumbersAreNeverAsked() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.99, "same"), new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.99, "same"));

        TagDedupeDecision decision = new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate("season 1", 5), List.of(entry("season 2")));

        assertEquals("NO_MATCH", decision.verdict());
        assertTrue(judge.asked.isEmpty());
    }

    @Test
    void atMostTheConfiguredNumberOfQuestions() {
        FakeJudge judge = new FakeJudge(new TagMatchJudgement(TagMatchVerdict.DIFFERENT, 0.9, "no"), null);

        TagDedupeDecision decision = new TagDedupeDecider(judge, 2, 0.9).decide(new DescriptionTagCandidate("x tag", 1),
                List.of(entry("a tag"), entry("b tag"), entry("c tag")));

        assertEquals("NO_MATCH", decision.verdict());
        assertEquals(2, judge.asked.size());
    }

    @Test
    void aPickedTagIsSuggestedOnlyWhenTheJudgeAgrees() {
        TagShortlistEntry starlight = entry("starlight");
        DescriptionTagCandidate moonlight = new DescriptionTagCandidate("moonlight", 4);
        TagDedupeDecision noMatch = TagDedupeDecision.noMatch(moonlight, "none");
        TagDedupeDecider sameTag = new TagDedupeDecider((candidate, tag, swapped) -> new TagMatchJudgement(TagMatchVerdict.ALIAS, 1.0, "synonym"), 3, 0.8);
        TagDedupeDecider kindOf = new TagDedupeDecider((candidate, tag, swapped) -> new TagMatchJudgement(TagMatchVerdict.IMPLIES, 0.9, "a kind"), 3, 0.8);
        TagDedupeDecider related = new TagDedupeDecider((candidate, tag, swapped) -> new TagMatchJudgement(TagMatchVerdict.RELATED, 1.0, "close"), 3, 0.8);

        TagDedupeDecision decision = sameTag.suggest(moonlight, "moonlight", starlight, noMatch);
        assertEquals(starlight.tag().id(), decision.tagId());
        assertEquals("ALIAS", decision.verdict());
        assertFalse(decision.autoApply(), "never without a person");
        assertEquals("IMPLIES", kindOf.suggest(moonlight, "moonlight", starlight, noMatch).verdict());

        assertSame(noMatch, related.suggest(moonlight, "moonlight", starlight, noMatch));
        assertSame(noMatch, kindOf.suggest(moonlight, "horseback riding", starlight, noMatch), "several words: must be the same tag");
        assertSame(noMatch, sameTag.suggest(moonlight, "double", entry("double feature"), noMatch), "the tag only adds words");
        assertSame(noMatch, sameTag.suggest(moonlight, "moonlight",
                new TagShortlistEntry(starlight.tag(), "starlight", 0.2, 0.69), noMatch), "not close enough");
    }

    @Test
    void theVerdictIsAskedBeforeTheReason() {
        assertEquals(List.of("verdict", "confidence", "reason"),
                List.copyOf(((java.util.Map<?, ?>) LlmTagMatchJudge.SCHEMA.get("properties")).keySet()));
    }

    @Test
    void aTagIsPickedAmongTheOnesNotNarrower() {
        TagShortlistEntry baking = entry("baking");
        TagNameCleanerTest.FakeLlm llm = new TagNameCleanerTest.FakeLlm("{\"tag\": \"baking\"}", "{\"tag\": \"none\"}", "not json");
        TagPicker picker = new TagPicker(llm, tools.jackson.databind.json.JsonMapper.builder().build());
        List<TagShortlistEntry> close = List.of(entry("overcooking"), entry("slow cooking"), entry("boring"), baking);

        assertSame(baking, picker.pick("cooking", close).orElseThrow());
        assertFalse(llm.asked.getFirst().contains("slow cooking") || llm.asked.getFirst().contains("overcooking"));
        assertTrue(picker.pick("cooking", close).isEmpty());
        assertTrue(picker.pick("cooking", close).isEmpty());
        assertTrue(picker.pick("cooking", List.of()).isEmpty());
    }

    private static TagDedupeDecision decide(TagMatchJudge judge, String name, CleanedTagNames cleaned, TagShortlistEntry... tags) {
        return new TagDedupeDecider(judge, 3, 0.9).decide(new DescriptionTagCandidate(name, 4), cleaned, part -> List.of(tags).stream()
                .filter(tag -> TagNameSimilarity.spellingSimilarity(part, tag.matchedName()) >= 0.8).toList());
    }

    @Test
    void cleanedNameOfAnExistingTagIsAnAliasOfItWithoutAsking() {
        TagShortlistEntry gardens = entry("gardens");

        TagDedupeDecision decision = decide(null, "garden themes", new CleanedTagNames(List.of("garden"), true), gardens);

        assertEquals("garden themes", decision.candidateName(), "the name the books have");
        assertEquals("ALIAS", decision.verdict());
        assertEquals(gardens.tag().id(), decision.tagId());
        assertEquals("garden", decision.suggestedName());
        assertTrue(decision.autoApply());
    }

    @Test
    void aTagTheNameDoesntSayGoesToReview() {
        TagDedupeDecision decision = decide(null, "being irate", new CleanedTagNames(List.of("irritated"), false), entry("irritated"));

        assertEquals("ALIAS", decision.verdict());
        assertFalse(decision.autoApply());
    }

    @Test
    void cleanedNameWithoutATagIsSuggested() {
        TagDedupeDecision decision = decide(null, "fantasy themes", new CleanedTagNames(List.of("fantasy"), true));

        assertEquals("NO_MATCH", decision.verdict());
        assertEquals("fantasy", decision.suggestedName(), "shown for review; a later tag of that name matches it");
    }

    @Test
    void aNameOfNoTagIsNoMatch() {
        assertEquals("NO_MATCH", decide(null, "a bit of", new CleanedTagNames(List.of(), true), entry("bit")).verdict());
    }

    @Test
    void aNameOfSeveralTagsIsAKindOfEach() {
        TagShortlistEntry mystery = entry("mystery");

        TagDedupeDecision decision = decide(null, "mystery thriller", new CleanedTagNames(List.of("mystery", "thriller"), true), mystery, entry("thriller"));

        assertEquals("IMPLIES", decision.verdict());
        assertEquals(mystery.tag().id(), decision.tagId());
        assertEquals(List.of("thriller"), decision.otherTagNames());
        assertTrue(decision.autoApply());
    }

    @Test
    void aNameOfSeveralTagsLosesTheWordsAroundThem() {
        TagDedupeDecision decision = decide(null, "contains gardens and magic", new CleanedTagNames(List.of("garden", "magic"), true), entry("garden"), entry("magic"));

        assertEquals("gardens and magic", decision.suggestedName());
        assertEquals(List.of("magic"), decision.otherTagNames());
        assertEquals("ceremony interrupted", TagNameCleaner.trimSurroundingWords("ceremony interrupted", List.of("interrupted", "ceremony")));
        assertEquals("sci-fi/fantasy cozy", TagNameCleaner.trimSurroundingWords("some sci-fi/fantasy cozy scenes", List.of("cozy", "sci-fi/fantasy")));
        assertEquals("person and magic", TagNameCleaner.trimSurroundingWords("more people then magic", List.of("person", "magic")), "\"person\" isn't written in it");
    }

    @Test
    void aMissingTagOfSeveralIsMadeUnlessItMayExist() {
        CleanedTagNames cleaned = new CleanedTagNames(List.of("interrupted", "ceremony"), true);

        TagDedupeDecision decision = decide(null, "ceremony interrupted", cleaned, entry("ceremony"));
        assertEquals("IMPLIES", decision.verdict());
        assertEquals(List.of("interrupted"), decision.otherTagNames());
        assertTrue(decision.autoApply());

        TagMatchJudge unsure = (candidate, tag, swapped) -> new TagMatchJudgement(TagMatchVerdict.ALIAS, 0.5, "maybe");
        assertFalse(decide(unsure, "ceremony interrupted", cleaned, entry("ceremony"), entry("interruptedd")).autoApply(),
                "it may be the existing tag, so a person decides");
        assertFalse(decide(null, "ceremony interrupted", new CleanedTagNames(cleaned.names(), false), entry("ceremony")).autoApply());

        assertEquals("NO_MATCH", decide(null, "ceremony interrupted", cleaned).verdict(), "none exists");
    }
}
