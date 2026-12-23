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

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class BookDescriptionTagExtractorTest {

    private final BookDescriptionTagExtractor extractor = new BookDescriptionTagExtractor();

    private Map<String, TagCandidate> extract(String html) {
        return extractor.extract(html, null).stream()
                .collect(Collectors.toMap(TagCandidate::getName, candidate -> candidate));
    }

    @Test
    @DisplayName("A labeled inline list gives normalized names that are kept even when unmatched")
    void labeledInlineList() {
        Map<String, TagCandidate> found = extract("<p>Alex finds a book.</p><p><b>Tags:</b> Fantasy, High/Low; time travel | #UrbanFantasy</p>");

        assertEquals(List.of("fantasy", "high/low", "time travel", "urban fantasy"), found.keySet().stream().sorted().toList());
        assertTrue(found.values().stream().allMatch(TagCandidate::isKeepIfUnmatched));
        assertFalse(found.containsKey("tags fantasy"));
    }

    @Test
    @DisplayName("A bare label takes the bullet list below it, up to the next paragraph")
    void labelWithListBelow() {
        Map<String, TagCandidate> found = extract("<p>Story.</p><p>Warnings:</p><ul><li>Comedy</li><li>Cliffhanger</li><li>no tragedy</li></ul><p>Thanks for reading!</p>");

        assertEquals(List.of("cliffhanger", "comedy"), found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("Exclusions drop a tag whoever found it")
    void exclusions() {
        Map<String, TagCandidate> found = extract("<p>Tags - mystery, thriller, sci-fi</p><p>Doesn't contain: tragedy</p><p>#tragedy</p><p>No: drama</p>");

        assertEquals(List.of("mystery", "sci fi", "thriller"), found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("Several labels in a row start a list; the last one decides whether it lists exclusions")
    void chainedLabels() {
        Map<String, TagCandidate> found = extract("<p>Sam Rivera had a tough week.</p>"
                + "<p>Warning contains: <span class=\"spoiler\">travel, rain, light rain.</span> If you&#39;re not a fan - look elsewhere.</p>"
                + "<p>Tags/Warnings: thunder</p><p>Warning does not contain: snow</p><p>#snow</p>");

        assertEquals(List.of("light rain", "rain", "thunder", "travel"), found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("An inline list ends with its sentence; \"don't like X\" is not a tag")
    void inlineListStopsAtSentenceEnd() {
        Map<String, TagCandidate> found = extract("<p>Contains: stealth, espionage and heist. Don't like stealth, don't read!</p><p>CW: Cliffhanger, drama</p>");

        assertEquals(List.of("cliffhanger", "drama", "espionage", "heist", "stealth"), found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("Hashtags and bracketed markers; brackets and numbers alone are not trusted")
    void hashtagsAndBrackets() {
        // Uses M/F because TagCandidateFindings.PAIRING_SIDES matches tokens from {m, f, t, x, h, nb}.
        Map<String, TagCandidate> found = extract("<p>[M/F] [Draft] A tale (see chapter 3 for more details) #scifi #2023 &amp; #HighFantasy</p>");

        assertEquals(List.of("draft", "high fantasy", "m/f", "scifi"), found.keySet().stream().sorted().toList());
        assertTrue(found.get("scifi").isKeepIfUnmatched());
        assertFalse(found.get("m/f").isKeepIfUnmatched());
    }

    @Test
    @DisplayName("Unlabeled lists of short items are guesses; sentences with commas are not lists")
    void unlabeledLists() {
        Map<String, TagCandidate> found = extract("<p>Mystery, stargazing, cozy, uplifting</p><p>This is a sentence, with commas, that should not count as a list of tags at all.</p>");

        assertEquals(List.of("cozy", "mystery", "stargazing", "uplifting"), found.keySet().stream().sorted().toList());
        assertTrue(found.values().stream().noneMatch(TagCandidate::isKeepIfUnmatched));
    }

    @Test
    @DisplayName("Plain prose gives nothing")
    void proseOnly() {
        assertTrue(extract("<p>Alice and Bob go shopping, buy a hat, and laugh. Then they go home.</p>").isEmpty());
    }

    @Test
    @DisplayName("Entities are decoded and + separates items")
    void entities() {
        Map<String, TagCandidate> found = extract("<p>Content warning&#58; hiking, camping &#43; sailing, etc.</p>");

        assertEquals(List.of("camping", "hiking", "sailing"), found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("The short description is read too")
    void shortDescription() {
        List<TagCandidate> found = extractor.extract("<p>Long text.</p>", "<p>Tags: cozy</p>");

        assertEquals(List.of("cozy"), found.stream().map(TagCandidate::getName).toList());
    }

    @Test
    @DisplayName("A label word alone on a line takes only a list after it, never a line of the story")
    void bareLabelNeedsAList() {
        assertTrue(extract("<p>Content</p><p>A story about two travelers</p>").isEmpty());
        assertEquals(List.of("cozy", "romance"), extract("<p>Tags</p><p>cozy, romance</p>").keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("Codes and an Oxford comma's \"and\" don't make odd names; slash names stay whole")
    void oddNamesFromRealDescriptions() {
        Map<String, TagCandidate> found = extract("<p>Tags: Alice / Bob, drama, and science/history, "
                + "item w/o</p><p>[RG 7842] [EC 3367] #265daf</p>");

        assertEquals(List.of("alice/bob", "drama", "item w/o", "science/history"),
                found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("Numbers that are part of a tag stay")
    void tagsWithShortNumbers() {
        Map<String, TagCandidate> found = extract("<p>Tags: season 1, vol 4, 3d, part 2</p>");

        assertEquals(List.of("3d", "part 2", "season 1", "vol 4"), found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("A pairing next to other words is a tag of its own; other slash names stay whole")
    void pairingsSplitOff() {
        // Uses M/F/M, f/f, and m/nb because TagCandidateFindings.PAIRING_SIDES matches tokens from {m, f, t, x, h, nb}.
        Map<String, TagCandidate> found = extract("<p>Tags: M/F/M adventure, cozy f/f, Alice/Bob, item w/o, m/nb</p>");

        assertEquals(List.of("adventure", "alice/bob", "cozy", "f/f", "item w/o", "m/f/m", "m/nb"),
                found.keySet().stream().sorted().toList());
    }

    @Test
    @DisplayName("Spring injects ordered strategy components and shared settings into the extractor")
    void springWiresOrderedStrategiesAndSettings() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(DescriptionTagExtractorSettings.class, () -> DescriptionTagExtractorSettings.of(
                    Set.of("mood"), Set.of("skip"), Set.of("placeholder")));
            context.scan("ws.furrify.worker.tagging");
            context.refresh();

            List<TagCandidateStrategy> strategies = context.getBeanProvider(TagCandidateStrategy.class).orderedStream().toList();
            assertEquals(List.of("labeled", "hashtag", "bracket", "list"),
                    strategies.stream().map(TagCandidateStrategy::name).toList());
            assertEquals(List.of(0.9, 0.8, 0.5, 0.4),
                    strategies.stream().map(TagCandidateStrategy::confidence).toList());
            assertEquals(List.of(true, true, false, false),
                    strategies.stream().map(TagCandidateStrategy::keepIfUnmatched).toList());

            BookDescriptionTagExtractor wired = context.getBean(BookDescriptionTagExtractor.class);
            // Input is ordered list -> bracket -> hashtag -> labeled to confirm @Order controls execution order.
            List<TagCandidate> found = wired.extract(
                    "<p>alpha, beta, gamma</p><p>[Draft]</p><p>#mystery</p><p>Mood: cozy, placeholder</p><p>Skip: drama</p><p>#drama</p>",
                    null);

            assertEquals(List.of("cozy", "mystery", "draft", "alpha", "beta", "gamma"),
                    found.stream().map(TagCandidate::getName).toList());
            assertEquals(List.of("labeled", "hashtag", "bracket", "list", "list", "list"),
                    found.stream().map(TagCandidate::getStrategy).toList());
        }
    }
}
