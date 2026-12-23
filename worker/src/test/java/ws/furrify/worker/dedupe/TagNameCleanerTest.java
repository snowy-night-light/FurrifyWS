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
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TagNameCleanerTest {

    static final class FakeLlm implements LlmClient {
        final List<String> asked = new ArrayList<>();
        final List<String> replies;

        /** Returns replies in order, repeating the last one. */
        FakeLlm(String... replies) {
            this.replies = List.of(replies);
        }

        @Override public boolean isConfigured() { return true; }
        @Override public boolean isReachable() { return true; }
        @Override public String chatModel() { return "fake"; }
        @Override public List<float[]> embed(List<String> texts) { throw new UnsupportedOperationException(); }

        @Override
        public String chatJson(String system, String user, Map<String, Object> schema) {
            asked.add(user);
            return replies.get(Math.min(asked.size(), replies.size()) - 1);
        }
    }

    private static CleanedTagNames clean(String name, String... replies) {
        return new TagNameCleaner(new FakeLlm(replies), JsonMapper.builder().build()).clean(name, List.of());
    }

    @Test
    void theTagsInANameAreRead() {
        assertEquals(new CleanedTagNames(List.of("fantasy"), true), clean("fantasy themes", "{\"tags\": [\"FANTASY\"]}"), "normalized like every tag name");
        assertEquals(new CleanedTagNames(List.of("mystery", "thriller"), true), clean("mystery thriller", "{\"tags\": [\"mystery\", \"thriller\"]}"));
        assertEquals(new CleanedTagNames(List.of(), true), clean("do not read on", "{\"tags\": []}"));
    }

    @Test
    void formsAndCorrectedSpellingsOfTheNamesWordsAreSure() {
        assertTrue(clean("magic usuage", "{\"tags\": [\"magic usage\"]}").sure());
        assertTrue(clean("take these seriously", "{\"tags\": [\"serious\"]}").sure());
        assertTrue(clean("wizard teleporting", "{\"tags\": [\"wizard teleportation\"]}").sure());
    }

    @Test
    void aTagWithOtherWordsThanTheNameIsUnsure() {
        assertEquals(new CleanedTagNames(List.of("person"), false), clean("more people", "{\"tags\": [\"person\"]}"));
    }

    @Test
    void aTagOnlySeenInTheHintIsReadAgainWithoutIt() {
        FakeLlm llm = new FakeLlm("{\"tags\": [\"cooking\"]}", "{\"tags\": [\"baking\"]}");

        CleanedTagNames cleaned = new TagNameCleaner(llm, JsonMapper.builder().build()).clean("baking", List.of("cooking"));

        assertEquals(new CleanedTagNames(List.of("baking"), true), cleaned);
        assertTrue(llm.asked.getLast().contains("look close: none"));
    }

    @Test
    void aTagInsideAnotherIsLeftOut() {
        assertEquals(List.of("double rainbow"), clean("double rainbow", "{\"tags\": [\"rainbow\", \"double rainbow\"]}").names());
    }

    @Test
    void aSentenceIsNoTag() {
        assertTrue(clean("one two three four five", "{\"tags\": [\"one\", \"two\", \"three\", \"four\", \"five\"]}").names().isEmpty());
    }

    @Test
    void unreadableAnswerKeepsTheName() {
        assertEquals(new CleanedTagNames(List.of("fantasy themes"), false), clean("fantasy themes", "not json"));
    }

    @Test
    void wordsJoinedByASlashStayJoined() {
        assertEquals(new CleanedTagNames(List.of("alice/bob"), true),
                clean("alice/bob", "{\"tags\": [\"alice\", \"bob\"]}"), "a slash-joined name is one tag as a whole");
        assertEquals(new CleanedTagNames(List.of("a/b"), true), clean("and b/a entries", "{\"tags\": [\"a/b\"]}"), "the sides in any order");
    }

    @Test
    void theLlmSeesTheClosestExistingTags() {
        FakeLlm llm = new FakeLlm("{\"tags\": [\"windy\"]}");
        new TagNameCleaner(llm, JsonMapper.builder().build()).clean("a windy day", List.of("windy", "stormy"));
        assertTrue(llm.asked.getFirst().contains("\"windy\", \"stormy\""));
    }
}
