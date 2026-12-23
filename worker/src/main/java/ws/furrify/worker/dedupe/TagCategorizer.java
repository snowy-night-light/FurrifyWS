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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Asks the LLM to choose a category for a new tag (an existing category, a new category name, or {@code "Others"}).
 * Runs in three steps instead of listing existing categories up front, because showing them first biased
 * the model toward picking the first category.
 */
@Slf4j
public class TagCategorizer implements LLMQuestionInterface {

    static final String FALLBACK_CATEGORY = "Others";

    private static final int MAX_CATEGORY_NAME_LENGTH = 40;
    private static final int MAX_EXAMPLE_TAGS_PER_CATEGORY = 8;
    private static final String NO_MATCHING_CATEGORY = "none";

    static final String SYSTEM_PROMPT = """
            You maintain the tag list of a library of fan fiction and art. Tags label what a work contains, \
            and every tag is in one category. You choose the category of a new tag. Answer only with the JSON asked for.""";

    // Property order matters: the model writes "meaning" before "category".
    private static final Map<String, Object> PROPOSED_CATEGORY_SCHEMA = new LinkedHashMap<>();

    static {
        PROPOSED_CATEGORY_SCHEMA.put("meaning", Map.of("type", "string"));
        PROPOSED_CATEGORY_SCHEMA.put("category", Map.of("type", "string"));
    }

    private final LlmClient llmClient;
    private final JsonMapper jsonMapper;

    public TagCategorizer(LlmClient llmClient, JsonMapper jsonMapper) {
        this.llmClient = llmClient;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Picks a category for {@code tagName}:
     * <ol>
     *     <li>Asks the LLM what the tag means and what broad category fits, without showing existing categories.</li>
     *     <li>If the proposed name matches an existing category (ignoring case/plurals/spacing), returns that existing spelling.</li>
     *     <li>Otherwise asks the LLM to pick an existing category and verifies a reader would expect the tag there;
     *         if rejected or none matches, returns the newly proposed category name.</li>
     * </ol>
     * Falls back to {@link #FALLBACK_CATEGORY} (matching existing spelling if present) when the reply is unusable or too long.
     */
    public String categorize(String tagName, Map<String, ? extends Collection<String>> tagsByCategory) {
        ProposedCategoryResponse proposed = requestJsonResponse(
                buildProposeCategoryPrompt(tagName), ProposedCategoryResponse.class, PROPOSED_CATEGORY_SCHEMA);
        if (proposed == null || proposed.category() == null || proposed.category().isBlank()
                || proposed.category().strip().length() > MAX_CATEGORY_NAME_LENGTH) {
            return findMatchingCategoryNameOrFallback(FALLBACK_CATEGORY, tagsByCategory.keySet());
        }
        String proposedCategory = proposed.category().strip();
        String matchedCategory = findMatchingCategoryNameOrFallback(proposedCategory, tagsByCategory.keySet());
        if (tagsByCategory.containsKey(matchedCategory) || tagsByCategory.isEmpty() || proposedCategory.equalsIgnoreCase(FALLBACK_CATEGORY)) {
            return matchedCategory;
        }
        List<String> categoryChoices = new ArrayList<>(tagsByCategory.keySet());
        categoryChoices.add(NO_MATCHING_CATEGORY);
        ExistingCategoryChoiceResponse existingChoice = requestJsonResponse(
                buildPickExistingCategoryPrompt(tagName, proposed, tagsByCategory),
                ExistingCategoryChoiceResponse.class,
                Map.of("category", Map.of("type", "string", "enum", categoryChoices)));
        if (existingChoice == null || !tagsByCategory.containsKey(existingChoice.category())) {
            return proposedCategory;
        }
        CategoryFitCheckResponse fitCheck = requestJsonResponse(
                buildVerifyCategoryFitPrompt(tagName, proposed, existingChoice.category()),
                CategoryFitCheckResponse.class,
                Map.of("expected", Map.of("type", "boolean")));
        return fitCheck != null && Boolean.TRUE.equals(fitCheck.expected()) ? existingChoice.category() : proposedCategory;
    }

    /**
     * Returns the existing category name with the same canonical spelling as {@code targetName}
     * (ignoring case, spacing, hyphens, and plurals), or {@code targetName} if none matches.
     */
    private static String findMatchingCategoryNameOrFallback(String targetName, Collection<String> existingCategories) {
        return existingCategories.stream()
                .filter(existingCategory -> TagNameSimilarity.hasSameCanonicalSpelling(existingCategory, targetName))
                .findFirst()
                .orElse(targetName);
    }

    /** Step 1 prompt: asks for the tag's meaning and a broad category without listing existing categories. */
    private static String buildProposeCategoryPrompt(String tagName) {
        return """
                Tag: "%s"
                First say in a few words what the tag means in such a work. Then name the category a library would list \
                it in: one or two plain words, plural, for the broad sort of thing it is, so wide that dozens of very \
                different tags fit, but still saying what those things are, never a word nearly any tag would fit \
                ("thunder" means a loud noise in a storm, its category is "Weather": "Thunder" and "Loud Weather" are too \
                narrow, "Things" is too wide). If you don't know what the tag means, the category is "%s".
                Reply with {"meaning": "...", "category": "..."}.""".formatted(tagName, FALLBACK_CATEGORY);
    }

    /** Step 2 prompt: asks which existing category (with up to {@link #MAX_EXAMPLE_TAGS_PER_CATEGORY} sample tags each) fits, or {@code "none"}. */
    private static String buildPickExistingCategoryPrompt(String tagName, ProposedCategoryResponse proposed,
                                                            Map<String, ? extends Collection<String>> tagsByCategory) {
        String categoryList = tagsByCategory.entrySet().stream()
                .map(entry -> "- \"" + entry.getKey() + "\"" + (entry.getValue().isEmpty() ? "" : entry.getValue().stream()
                        .limit(MAX_EXAMPLE_TAGS_PER_CATEGORY).map(exampleTag -> "\"" + exampleTag + "\"")
                        .collect(Collectors.joining(", ", " (has ", ")"))))
                .collect(Collectors.joining("\n"));
        return """
                Tag: "%s" (%s)
                Sort of thing: "%s"
                Existing categories:
                %s
                Which existing category is for this sort of thing? It may be named with another word for it or be a \
                wider sort that includes it. The tag must be the same sort of thing as the category's name and tags say; \
                being found in the same works or being about a similar subject is not enough.
                Reply with {"category": "..."}, the name exactly as above, or "%s" when no category is for it."""
                .formatted(tagName, proposed.meaning(), proposed.category(), categoryList, NO_MATCHING_CATEGORY);
    }

    /** Step 3 prompt: double-checks whether a reader browsing {@code existingCategory} by name alone would expect {@code tagName}. */
    private static String buildVerifyCategoryFitPrompt(String tagName, ProposedCategoryResponse proposed, String existingCategory) {
        return """
                Tag: "%s" (%s)
                Sort of thing: "%s"
                Category: "%s"
                Someone looks through the category "%s" knowing only its name. Would they expect to find this tag there, \
                because it is one of the things the name stands for? Not when it is only connected to them ("umbrella" \
                is not one of "Weather", "thunder" is).
                Reply with {"expected": true or false}.""".formatted(tagName, proposed.meaning(), proposed.category(), existingCategory, existingCategory);
    }

    /** Sends {@code prompt} with a required JSON object schema and parses the reply, returning {@code null} on failure. */
    private <T> T requestJsonResponse(String prompt, Class<T> responseType, Map<String, Object> schemaProperties) {
        String reply = llmClient.chatJson(SYSTEM_PROMPT, prompt,
                Map.of("type", "object", "properties", schemaProperties, "required", List.copyOf(schemaProperties.keySet())));
        try {
            return jsonMapper.readValue(reply, responseType);
        } catch (RuntimeException e) {
            log.warn("Unreadable answer from the LLM about a category: {}", reply);
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProposedCategoryResponse(String meaning, String category) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExistingCategoryChoiceResponse(String category) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CategoryFitCheckResponse(Boolean expected) {
    }
}
