/*
 * furrify-storage-service - Furrify Workspace Project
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
package ws.furrify.storage.service.book;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DescriptionTagSplitterTest {

    private static DescriptionTagSplitter.SplitResult split(String name, String... known) {
        return DescriptionTagSplitter.splitByKnownTags(name, Set.of(known));
    }

    @Test
    void compoundOfTwoTagsBecomesBoth() {
        var split = split("magic potion spells", "magic potion", "spell");
        assertEquals(List.of("magic potion", "spell"), split.matchedTagNames(), "the plural is read as the singular tag");
        assertEquals(List.of(), split.unmatchedLeftovers());
    }

    @Test
    void partNoTagHasStaysAsLeftover() {
        var split = split("magic potion spells", "magic potion");
        assertEquals(List.of("magic potion"), split.matchedTagNames());
        assertEquals(List.of("spells"), split.unmatchedLeftovers(), "kept as written, for dedupe or a later tag");
    }

    @Test
    void longestKnownPieceWins() {
        var split = split("magic potion spells", "magic", "potion", "magic potion", "spell");
        assertEquals(List.of("magic potion", "spell"), split.matchedTagNames());
    }

    @Test
    void nothingKnownKeepsTheWholeName() {
        var split = split("magic potion spells", "windy");
        assertEquals(List.of(), split.matchedTagNames());
        assertEquals(List.of("magic potion spells"), split.unmatchedLeftovers());
    }

    @Test
    void singleWordPluralFindsItsTag() {
        assertEquals(List.of("spell"), split("spells", "spell").matchedTagNames());
    }

    @Test
    void fillerBetweenTagsIsDropped() {
        var split = split("magic and transformation", "magic", "transformation");
        assertEquals(List.of("magic", "transformation"), split.matchedTagNames());
        assertEquals(List.of(), split.unmatchedLeftovers());
    }

    @Test
    void leftoversInTheMiddleStayTogether() {
        var split = split("magic dark curses transformation", "magic", "transformation");
        assertEquals(List.of("dark curses"), split.unmatchedLeftovers());
    }

    @Test
    void possiblePiecesCoverEverySplitWithSingulars() {
        Set<String> pieces = DescriptionTagSplitter.candidateWordPhrases("magic potion spells");
        assertTrue(pieces.containsAll(Set.of("magic", "magic potion", "spells", "spell", "potion spell",
                "magic potion spells", "magic potion spell")));
    }

    @Test
    void slashNamesAreNeverSplit() {
        var split = split("alice smith/bob jones", "jones", "alice smith");
        assertEquals(List.of(), split.matchedTagNames());
        assertEquals(List.of("alice smith/bob jones"), split.unmatchedLeftovers());
        assertTrue(DescriptionTagSplitter.candidateWordPhrases("alice smith/bob jones").isEmpty());
    }

    @Test
    void slashSidesThatAreTagsAreFound() {
        String name = "urban/adventures/mystery";
        assertTrue(DescriptionTagSplitter.candidateSlashParts(name).containsAll(Set.of("urban", "adventures", "adventure", "mystery")));

        assertEquals(List.of("urban", "adventure"),
                DescriptionTagSplitter.findKnownSlashParts(name, Set.of("urban", "adventure", "rain")),
                "sides no tag has are just skipped; the plural finds its tag");
        assertEquals(List.of("alice smith", "bob jones"),
                DescriptionTagSplitter.findKnownSlashParts("alice smith/bob jones", Set.of("alice smith", "bob jones", "jones")),
                "a side is matched whole, never cut into words");
    }

    @Test
    void shortSlashCodesAndPlainNamesHaveNoSlashSides() {
        assertTrue(DescriptionTagSplitter.candidateSlashParts("a/b/c").isEmpty());
        assertEquals(List.of(), DescriptionTagSplitter.findKnownSlashParts("a/b", Set.of("a", "b")));
        assertTrue(DescriptionTagSplitter.candidateSlashParts("magic potion").isEmpty());
    }
}
