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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Asks the LLM to classify two tag names into one {@link TagMatchVerdict} using a strict JSON schema. Unreadable replies default to DIFFERENT. */
@Slf4j
public class LlmTagMatchJudge implements TagMatchJudge, LLMQuestionInterface {

    static final String SYSTEM = """
            You maintain the tag list of a library of fan fiction and art. Tags label what a work contains \
            (themes, species, kinks, warnings, genres). You decide whether two tag names are the same tag. \
            Be strict: when unsure, never answer "alias". Answer only with the JSON asked for.""";

    /** Property order matters: generating {@code verdict} before {@code reason} produces better answers. */
    private static final Map<String, Object> PROPERTIES = new LinkedHashMap<>();

    static {
        PROPERTIES.put("verdict", Map.of("type", "string", "enum", List.of("alias", "implies", "related", "different")));
        PROPERTIES.put("confidence", Map.of("type", "number"));
        PROPERTIES.put("reason", Map.of("type", "string"));
    }

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", PROPERTIES,
            "required", List.of("verdict", "confidence", "reason"));

    private final LlmClient llm;
    private final JsonMapper jsonMapper;

    public LlmTagMatchJudge(LlmClient llm, JsonMapper jsonMapper) {
        this.llm = llm;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public TagMatchJudgement judge(DescriptionTagCandidate candidate, TagShortlistEntry entry, boolean swapped) {
        String reply = llm.chatJson(SYSTEM, prompt(candidate, entry, swapped), SCHEMA);
        TagMatchJudgement judgement = parse(reply);
        if (swapped && judgement.verdict() == TagMatchVerdict.IMPLIES) {
            // When swapped, "A implies B" means the existing tag is narrower than the candidate.
            judgement = new TagMatchJudgement(TagMatchVerdict.RELATED, judgement.confidence(), judgement.reason());
        }
        return judgement;
    }

    /** Places the existing tag first when {@code swapped} is true. */
    static String prompt(DescriptionTagCandidate candidate, TagShortlistEntry entry, boolean swapped) {
        ExistingTag tag = entry.tag();
        String candidateText = "\"" + candidate.name() + "\" (written in the descriptions of " + candidate.books() + " works)";
        StringBuilder tagText = new StringBuilder("\"" + tag.normalizedName() + "\" (an existing tag");
        if (tag.category() != null && !tag.category().isBlank()) {
            tagText.append(", category \"").append(tag.category()).append('"');
        }
        if (!tag.aliases().isEmpty()) {
            tagText.append(", also written as ").append(String.join(", ", tag.aliases().stream().limit(8).map(alias -> "\"" + alias + "\"").toList()));
        }
        tagText.append(')');

        String first = swapped ? tagText.toString() : candidateText;
        String second = swapped ? candidateText : tagText.toString();
        return """
                Tag A: %s
                Tag B: %s

                Which is true?
                - "alias": A and B are the same tag. Every work that should have A should have B and the other way round. \
                Spelling variants, typos, abbreviations, singular/plural and exact synonyms are aliases.
                - "implies": A is a narrower, more specific kind of B. Every A work is a B work, but not every B work is an A work: \
                "dark fantasy" is a kind of "fantasy", "sonnet" is a kind of "poem".
                - "related": about the same subject but a different tag: broader, an opposite role, a different detail, \
                or something that often comes with B, leads to it or follows from it without being a kind of it: \
                "thunder" and "rain" are related.
                - "different": unrelated, or you don't know what one of them means.

                Reply with {"verdict": "...", "confidence": <0 to 1>, "reason": "<one short sentence>"}."""
                .formatted(first, second);
    }

    TagMatchJudgement parse(String reply) {
        try {
            Answer answer = jsonMapper.readValue(reply, Answer.class);
            TagMatchVerdict verdict = TagMatchVerdict.valueOf(answer.verdict().strip().toUpperCase(Locale.ROOT));
            double confidence = answer.confidence() == null ? 0 : Math.clamp(answer.confidence(), 0, 1);
            return new TagMatchJudgement(verdict, confidence, answer.reason() == null ? "" : answer.reason().strip());
        } catch (RuntimeException e) {
            log.warn("Unreadable answer from the LLM, counted as \"different\": {}", reply);
            return new TagMatchJudgement(TagMatchVerdict.DIFFERENT, 0, "unreadable answer");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Answer(String verdict, Double confidence, String reason) {
    }
}
