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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Asks the LLM to pick at most one existing tag matching a candidate, used only for review suggestions. */
@Slf4j
public class TagPicker implements LLMQuestionInterface {

    private static final String NONE = "none";

    private final LlmClient llm;
    private final JsonMapper jsonMapper;

    public TagPicker(LlmClient llm, JsonMapper jsonMapper) {
        this.llm = llm;
        this.jsonMapper = jsonMapper;
    }

    public Optional<TagShortlistEntry> pick(String name, List<TagShortlistEntry> looselyClose) {
        List<TagShortlistEntry> entries = looselyClose.stream()
                .filter(entry -> !TagNameSimilarity.numbersDiffer(name, entry.matchedName())
                        && !TagNameSimilarity.pairingSizesDiffer(name, entry.matchedName())
                        && !TagDedupeDecider.isBroaderThan(name, entry.matchedName()))
                .toList();
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        List<String> answers = Stream.concat(entries.stream().map(TagShortlistEntry::matchedName), Stream.of(NONE)).distinct().toList();
        String reply = llm.chatJson(TagNameCleaner.SYSTEM, prompt(name, entries), Map.of(
                "type", "object",
                "properties", Map.of("tag", Map.of("type", "string", "enum", answers)),
                "required", List.of("tag")));
        try {
            String tag = jsonMapper.readValue(reply, Answer.class).tag();
            return entries.stream().filter(entry -> entry.matchedName().equals(tag)).findFirst();
        } catch (RuntimeException e) {
            log.warn("Unreadable answer from the LLM, counted as none: {}", reply);
            return Optional.empty();
        }
    }

    private static String prompt(String name, List<TagShortlistEntry> entries) {
        boolean oneWord = TagDedupeDecider.wordCount(name) == 1;
        return """
                The description of a work names the tag "%1$s", which isn't in the tag list. These tags are:
                %2$s
                Which of them would a reader who looks for "%1$s" search for instead? Pick the one that means the same%3$s. \
                Never pick one that is narrower than "%1$s", has a detail "%1$s" doesn't have%4$s, or is only about a similar \
                subject. Most names have none: then answer "none".
                Reply with {"tag": "..."}.""".formatted(name,
                entries.stream().map(entry -> "- \"" + entry.matchedName() + "\"").collect(Collectors.joining("\n")),
                oneWord ? ", or else the general tag that every \"" + name + "\" work belongs under" : "",
                oneWord ? "" : ", lacks a detail it has");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Answer(String tag) {
    }
}
