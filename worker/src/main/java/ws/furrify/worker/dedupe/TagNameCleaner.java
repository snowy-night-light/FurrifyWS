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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;
import ws.furrify.core.utils.TagNameNormalizer;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Uses the LLM to extract normalized tag names from a description tag string, guided by close existing tags.
 * If a returned word does not match the input, it retries without hints so the model confirms it wasn't copied from hints.
 */
@Slf4j
public class TagNameCleaner implements LLMQuestionInterface {

    // More than this is treated as a sentence rather than tags.
    private static final int MAX_TAGS = 4;
    // Shared prefix length treated as the same word stem (e.g. "teleporting" / "teleportation").
    private static final int SAME_WORD_START = 4;
    private static final double SAME_WORD_SPELLING = 0.6;

    static final String SYSTEM = """
            You maintain the tag list of a library of fan fiction and art. Tags label what a work contains \
            (themes, species, kinks, warnings, genres). You are given a piece of text cut out of a description and \
            write down the tags it names. Answer only with the JSON asked for.""";
    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of("tags", Map.of("type", "array", "items", Map.of("type", "string"))),
            "required", List.of("tags"));

    private final LlmClient llm;
    private final JsonMapper jsonMapper;

    public TagNameCleaner(LlmClient llm, JsonMapper jsonMapper) {
        this.llm = llm;
        this.jsonMapper = jsonMapper;
    }

    /** Extracts normalized tags from {@code name}, using {@code closeTags} as hints. */
    public CleanedTagNames clean(String name, List<String> closeTags) {
        CleanedTagNames cleaned = extractTags(name, closeTags);
        return cleaned.sure() || closeTags.isEmpty() ? cleaned : extractTags(name, List.of());
    }

    private CleanedTagNames extractTags(String name, List<String> closeTags) {
        String reply = llm.chatJson(SYSTEM, prompt(name, closeTags), SCHEMA);
        List<String> tags;
        try {
            tags = removeSubphraseTags(jsonMapper.readValue(reply, Answer.class).tags().stream()
                    .map(TagNameNormalizer::normalize)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList());
        } catch (RuntimeException e) {
            log.warn("Unreadable answer from the LLM, the name stays as it is: {}", reply);
            return new CleanedTagNames(List.of(name), false);
        }
        if (tags.size() > MAX_TAGS) {
            return new CleanedTagNames(List.of(), true);
        }
        if (!tags.isEmpty() && !preservesSlashTokens(name, tags)) {
            return new CleanedTagNames(List.of(name), true); // Keep slash-joined names (e.g. pairings) intact as a single tag.
        }
        return new CleanedTagNames(tags, tags.stream().allMatch(tag -> allWordsAppearIn(name, tag)));
    }

    /** Drops tags whose words are already contained as a subphrase inside another returned tag. */
    private static List<String> removeSubphraseTags(List<String> tags) {
        return tags.stream()
                .filter(tag -> tags.stream().noneMatch(other -> !other.equals(tag) && (" " + other + " ").contains(" " + tag + " ")))
                .toList();
    }

    static String prompt(String name, List<String> closeTags) {
        return """
                Text: "%s"
                Existing tags that look close: %s
                Which tags does the text name? Work it out in this order:
                1. Drop every word that isn't part of a tag: words of the sentence around it, and words that only say \
                that it is there, how much, how often, how strong or how sure ("this story contains a bit of rain again" is ["rain"]).
                2. If what is left names separate things, next to each other or joined by "and", "with" or a comma, give \
                each its own tag ("rain thunder" is ["rain", "thunder"]). What happens to a thing is a tag of its own too, \
                never dropped ("wedding interrupted" is ["wedding", "interrupted"]). \
                Words that only mean something together are one tag ("thunder storm" is ["thunder storm"]).
                3. Keep a word that makes it a narrower kind of the thing: who, where, which body part, which species, \
                with what ("winter storm" is ["winter storm"], "school wedding" is ["school wedding"]).
                4. Write each tag as a dictionary would list it: typos fixed to what the text most likely means among \
                such works, singular unless the word has no singular, and a state or feeling as its plain, common \
                adjective or noun ("she behaves sadly" is ["sad"]).
                5. If an existing tag above says exactly the same, write it with that tag's words. Never use an existing \
                tag only because it is close, and never add anything the text doesn't say.
                6. If nothing is left that a reader could search for, give []: a loose part of a sentence, a note to the \
                reader, a word of amount or size without the thing it measures.
                Words joined by "/" stay joined as written.
                Reply with {"tags": [...]}."""
                .formatted(name, closeTags.isEmpty() ? "none" : closeTags.stream().map(tag -> "\"" + tag + "\"").collect(Collectors.joining(", ")));
    }

    /** True when every slash-separated token in {@code name} remains together in some tag (order-insensitive). */
    private static boolean preservesSlashTokens(String name, List<String> tags) {
        return Arrays.stream(name.split(" ")).filter(word -> word.contains("/"))
                .allMatch(word -> tags.stream().anyMatch(tag -> tag.contains("/")
                        && List.of(tag.split("[ /]")).containsAll(List.of(word.split("/")))));
    }

    /** True when every word in {@code tag} matches a word or spelling variant in {@code name}. */
    static boolean allWordsAppearIn(String name, String tag) {
        return Arrays.stream(tag.split("[ /]")).allMatch(word ->
                Arrays.stream(name.split("[ /]")).anyMatch(original -> isSameOrSimilarWord(original, word)));
    }

    /** Trims {@code name} to the span covering its extracted {@code tags}, or joins {@code tags} with " and " if a word was altered. */
    static String trimSurroundingWords(String name, List<String> tags) {
        if (!tags.stream().allMatch(tag -> allWordsAppearIn(name, tag))) {
            return String.join(" and ", tags);
        }
        List<String> words = List.of(name.split(" "));
        List<String> ofTags = words.stream()
                .filter(word -> tags.stream().flatMap(tag -> Arrays.stream(tag.split("[ /]"))).anyMatch(tagWord -> allWordsAppearIn(word, tagWord)))
                .toList();
        return String.join(" ", words.subList(words.indexOf(ofTags.getFirst()), words.lastIndexOf(ofTags.getLast()) + 1));
    }

    private static boolean isSameOrSimilarWord(String original, String word) {
        return original.equals(word)
                || TagNameNormalizer.singular(original).equals(TagNameNormalizer.singular(word))
                || original.length() >= SAME_WORD_START && word.length() >= SAME_WORD_START
                && (original.startsWith(word.substring(0, SAME_WORD_START)) || TagNameSimilarity.spellingSimilarity(original, word) >= SAME_WORD_SPELLING);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Answer(List<String> tags) {
    }
}
