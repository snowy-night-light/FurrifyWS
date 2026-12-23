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
package ws.furrify.worker.service.worker.tag;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.openapitools.model.TagDedupeDecisionRequest;
import org.openapitools.model.TagDedupeWorkDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import ws.furrify.core.entity.BaseEntityRepository;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.core.utils.SecurityContextUtils;
import ws.furrify.openapi.gen.storage.api.TagDedupeV1RestControllerApiClient;
import ws.furrify.worker.dedupe.DescriptionTagCandidate;
import ws.furrify.worker.dedupe.CleanedTagNames;
import ws.furrify.worker.dedupe.TagDedupeDecision;
import ws.furrify.worker.dedupe.TagDedupeDecider;
import ws.furrify.worker.dedupe.LlmClient;
import ws.furrify.worker.dedupe.LlmUnavailableException;
import ws.furrify.worker.dedupe.TagShortlister;
import ws.furrify.worker.dedupe.TagCategorizer;
import ws.furrify.worker.dedupe.LlmTagMatchJudge;
import ws.furrify.worker.dedupe.TagNameCleaner;
import ws.furrify.worker.dedupe.TagPicker;
import ws.furrify.worker.dedupe.ExistingTag;
import ws.furrify.worker.domain.worker.WorkStatus;
import ws.furrify.worker.domain.worker.tag.TagDedupeUserWorkerTask;
import ws.furrify.worker.dto.worker.tag.TagDedupeUserWorkerTaskDTO;
import ws.furrify.worker.dto.worker.tag.request.PatchTagDedupeUserWorkerTaskRequest;
import ws.furrify.worker.service.worker.UserWorkerTaskBaseEntityService;
import ws.furrify.worker.shared.plugin.exception.WorkerErrors;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static ws.furrify.core.utils.FeignErrorUtils.describe;
import static ws.furrify.core.utils.FeignErrorUtils.isServiceUnavailable;
import static ws.furrify.worker.domain.worker.WorkStatus.IN_PROGRESS;

/**
 * Runs tag deduplication for one library: fetches unmatched candidates, embeds and cleans them, judges matches
 * with {@link TagDedupeDecider}, and posts decisions back in batches while periodically saving task progress.
 */
@Service
@Slf4j
public class TagDedupeUserWorkerTaskEntityService extends UserWorkerTaskBaseEntityService<TagDedupeUserWorkerTask, TagDedupeUserWorkerTaskDTO, PatchTagDedupeUserWorkerTaskRequest> {

    private static final int SEND_EVERY = 25;
    private static final int EMBED_BATCH = 64;
    private static final Duration SAVE_PROGRESS_EVERY = Duration.ofSeconds(5);
    // Enough for ~10,000 candidates.
    private static final int MAX_LOG_LENGTH = 1_000_000;
    private static final Duration RETRY_LATER = Duration.ofMinutes(15);

    private final TagDedupeV1RestControllerApiClient storageClient;
    private final LlmClient llm;
    private final TagShortlister shortlister;
    /** Looser shortlister for cleaning hints and review suggestions. */
    private final TagShortlister hints = new TagShortlister(0.6, 0.6, 8);
    private final TagDedupeDecider decider;
    private final TagNameCleaner cleaner;
    private final TagPicker picker;
    private final TagCategorizer categorizer;
    /** Cached by model and name since tag names repeat across runs. */
    private final Cache<String, float[]> embeddings = Caffeine.newBuilder().maximumSize(300_000).build();

    @Value("${furrify.worker.tasks.tag-dedupe.enabled:true}")
    private boolean enabled;
    @Value("${furrify.worker.tasks.tag-dedupe.max-concurrent:1}")
    private int maxConcurrentTasks;
    @Value("${furrify.worker.tasks.tag-dedupe.candidates-per-run:300}")
    private int candidatesPerRun;

    @Value("${furrify.worker.tasks.tag-dedupe.review-min-confidence:0.7}")
    private double reviewMinConfidence;

    private final double autoApplyConfidence;
    @Value("${furrify.worker.tasks.tag-dedupe.embed-model:bge-m3}")
    private String embedModel;
    private final AtomicBoolean notConfiguredLogged = new AtomicBoolean();

    @Autowired
    public TagDedupeUserWorkerTaskEntityService(BaseEntityRepository<TagDedupeUserWorkerTask> entityRepository,
                                                BaseDTOMapper<TagDedupeUserWorkerTask, TagDedupeUserWorkerTaskDTO, PatchTagDedupeUserWorkerTaskRequest> dtoMapper,
                                                AsyncUtils asyncUtils,
                                                TagDedupeV1RestControllerApiClient storageClient,
                                                LlmClient llm,
                                                JsonMapper jsonMapper,
                                                @Value("${furrify.worker.tasks.tag-dedupe.min-spelling-similarity:0.8}") double minSpelling,
                                                @Value("${furrify.worker.tasks.tag-dedupe.min-embedding-similarity:0.8}") double minMeaning,
                                                @Value("${furrify.worker.tasks.tag-dedupe.shortlist-size:5}") int shortlistSize,
                                                @Value("${furrify.worker.tasks.tag-dedupe.questions-per-name:3}") int questionsPerName,
                                                @Value("${furrify.worker.tasks.tag-dedupe.auto-apply-confidence:0.8}") double autoApplyConfidence) {
        super(entityRepository, dtoMapper, asyncUtils);
        this.storageClient = storageClient;
        this.llm = llm;
        this.shortlister = new TagShortlister(minSpelling, minMeaning, shortlistSize);
        this.autoApplyConfidence = autoApplyConfidence;
        this.decider = new TagDedupeDecider(new LlmTagMatchJudge(llm, jsonMapper), questionsPerName, autoApplyConfidence);
        this.cleaner = new TagNameCleaner(llm, jsonMapper);
        this.picker = new TagPicker(llm, jsonMapper);
        this.categorizer = new TagCategorizer(llm, jsonMapper);
    }

    @Override
    @Transactional
    protected TagDedupeUserWorkerTaskDTO handlePatch(UUID id, PatchTagDedupeUserWorkerTaskRequest patchDto) {
        TagDedupeUserWorkerTaskDTO task = getById(id);
        if (task.getStatus() == IN_PROGRESS) {
            throw new ServiceLogicException(WorkerErrors.TASK_DOESNT_ALLOW_UPDATE_WITH_STATUS.getErrorMessage(id, task.getStatus().name()));
        }
        task.setStatus(WorkStatus.NOT_STARTED);
        return super.handlePatch(id, patchDto);
    }

    @Override
    protected boolean canStart(TagDedupeUserWorkerTaskDTO task) {
        return llm.isReachable();
    }

    @Override
    protected void processTask(TagDedupeUserWorkerTaskDTO task) {
        SecurityContextUtils.mockFeignClientSecurityContext(task.getOwnerId());
        Progress progress = new Progress();
        try {
            UUID libraryId = task.getSourceLibraryReferenceId();
            // Track seen names so a name re-sent by storage terminates the loop instead of repeating forever.
            Set<String> seenCandidateNames = new HashSet<>();
            // Reused across batches so later tags see categories chosen earlier in this run.
            Map<String, Set<String>> tagNamesByCategory = new TreeMap<>();

            while (true) {
                Optional<TagDedupeWorkDTO> fetchedWork = fetchWorkBatch(task, libraryId, progress);
                if (fetchedWork.isEmpty()) {
                    return;
                }
                TagDedupeWorkDTO workBatch = fetchedWork.get();
                List<DescriptionTagCandidate> batchCandidates = extractUnseenCandidates(workBatch, seenCandidateNames);
                if (batchCandidates.isEmpty()) {
                    break;
                }
                progress.log("Reading " + batchCandidates.size() + " new names, with " + (workBatch.getTags() == null ? 0 : workBatch.getTags().size()) + " tags to compare them with");
                saveProgress(task.getId(), progress);

                TagVocabulary vocabulary = prepareVocabulary(workBatch, tagNamesByCategory);
                PreparedBatch preparedBatch = embedAndCleanCandidates(task, batchCandidates, vocabulary, progress);
                if (preparedBatch == null) {
                    return;
                }
                if (!judgeAndSubmitDecisions(task, libraryId, batchCandidates, vocabulary, preparedBatch, tagNamesByCategory, progress)) {
                    return;
                }
                progress.log(progress.checked + " names checked so far, " + progress.applied + " applied, " + progress.review + " sent to review");
                saveProgress(task.getId(), progress);
            }
            log.info("Task {}: library {} done: {} names checked, {} applied, {} sent to review", task.getId(), libraryId, progress.checked, progress.applied, progress.review);
            progress.log("Done");
            saveProgress(task.getId(), progress);
            succeedTask(task);
        } catch (Exception e) {
            if (isServiceUnavailable(e)) {
                saveProgress(task.getId(), progress);
                rescheduleTask(task, "Storage service unavailable", RETRY_LATER);
                return;
            }
            failTask(task, "Tag dedupe failed: " + describe(e), e);
        } finally {
            SecurityContextUtils.clearFeignClientSecurityContext();
        }
    }

    /** Phase 1: fetches the next work batch, or fails/reschedules the task and returns empty. */
    private Optional<TagDedupeWorkDTO> fetchWorkBatch(TagDedupeUserWorkerTaskDTO task, UUID libraryId, Progress progress) {
        try {
            // Generated clients return a 404 response with an empty body instead of throwing.
            var workResponse = storageClient.tagDedupeV1RestControllerWork(libraryId, candidatesPerRun);
            if (workResponse.getStatusCode().value() == 404) {
                failTask(task, "Storage found no library " + libraryId + " owned by " + task.getOwnerId());
                return Optional.empty();
            }
            TagDedupeWorkDTO body = workResponse.getBody();
            return Optional.of(body != null ? body : new TagDedupeWorkDTO());
        } catch (feign.FeignException.NotFound e) {
            failTask(task, "Library " + libraryId + " not found");
            return Optional.empty();
        } catch (Exception e) {
            if (isServiceUnavailable(e)) {
                saveProgress(task.getId(), progress);
                rescheduleTask(task, "Storage service unavailable", RETRY_LATER);
                return Optional.empty();
            }
            failTask(task, "Failed to fetch tag dedupe work: " + describe(e), e);
            return Optional.empty();
        }
    }

    private static List<DescriptionTagCandidate> extractUnseenCandidates(TagDedupeWorkDTO workBatch, Set<String> seenCandidateNames) {
        if (workBatch.getCandidates() == null) {
            return List.of();
        }
        return workBatch.getCandidates().stream()
                .map(candidate -> new DescriptionTagCandidate(candidate.getName(), candidate.getBooks() == null ? 0 : candidate.getBooks()))
                .filter(candidate -> seenCandidateNames.add(candidate.name()))
                .toList();
    }

    private TagVocabulary prepareVocabulary(TagDedupeWorkDTO workBatch, Map<String, Set<String>> tagNamesByCategory) {
        List<ExistingTag> existingTags = workBatch.getTags() == null ? List.of() : workBatch.getTags().stream()
                .map(tag -> new ExistingTag(tag.getId(), tag.getName(), tag.getNormalizedName(), tag.getAliases(), tag.getCategory()))
                .toList();
        // Seed empty categories as well so the categorizer knows every existing category in the library.
        if (workBatch.getCategories() != null) {
            workBatch.getCategories().forEach(category -> tagNamesByCategory.computeIfAbsent(category, unused -> new LinkedHashSet<>()));
        }
        existingTags.stream().filter(tag -> tag.category() != null)
                .forEach(tag -> tagNamesByCategory.computeIfAbsent(tag.category(), unused -> new LinkedHashSet<>()).add(tag.name()));

        List<TagShortlister.NamedTag> expandedExistingTagNames = TagShortlister.expandTagNames(existingTags);
        CommonNames commonDescriptionNames = CommonNames.of(workBatch.getCommonNames());
        // Maps both real tag IDs and synthetic common-name IDs to display names for progress logging.
        Map<UUID, String> displayNameByTagId = new HashMap<>(commonDescriptionNames.nameById());
        existingTags.forEach(tag -> displayNameByTagId.put(tag.id(), tag.name()));
        return new TagVocabulary(expandedExistingTagNames, commonDescriptionNames, displayNameByTagId);
    }

    /**
     * Phase 2: embeds all names, cleans all candidates, then embeds newly cleaned names before judging
     * so a small GPU only swaps between the embedding model and chat model once per batch.
     * Returns {@code null} if interrupted or rescheduled because a model is unavailable.
     */
    private PreparedBatch embedAndCleanCandidates(TagDedupeUserWorkerTaskDTO task,
                                                  List<DescriptionTagCandidate> batchCandidates,
                                                  TagVocabulary vocabulary,
                                                  Progress progress) {
        Map<String, CleanedTagNames> cleanedNamesByCandidate = new HashMap<>();
        Map<String, float[]> embeddingsByName;
        try {
            embeddingsByName = embedCandidatesAndTags(batchCandidates, concat(vocabulary.expandedTagNames(), vocabulary.commonDescriptionNames().asNamedTags()));
            for (DescriptionTagCandidate candidate : batchCandidates) {
                if (Thread.currentThread().isInterrupted()) {
                    log.warn("Task thread interrupted for task {}", task.getId());
                    saveProgress(task.getId(), progress);
                    return null;
                }
                saveProgressIfDue(task.getId(), progress);
                cleanedNamesByCandidate.put(candidate.name(), cleaner.clean(candidate.name(), findHintTagNames(candidate, vocabulary.expandedTagNames(), embeddingsByName)));
            }
            // Embed newly extracted cleaned names so shortlisting after cleaning can use meaning similarity too.
            populateEmbeddings(embeddingsByName, cleanedNamesByCandidate.values().stream()
                    .flatMap(cleaned -> cleaned.names().stream())
                    .distinct()
                    .toList());
            return new PreparedBatch(cleanedNamesByCandidate, embeddingsByName);
        } catch (LlmUnavailableException e) {
            log.warn("Task {}: names can't be embedded or read, waiting for the models: {}", task.getId(), e.getMessage());
            progress.log("Waiting for the models, the names can't be embedded or read: " + e.getMessage());
            saveProgress(task.getId(), progress);
            rescheduleTask(task, "LLM or embedding model not available", RETRY_LATER);
            return null;
        }
    }

    /**
     * Phase 3: judges each candidate and submits decisions in batches, flushing completed work on interrupt or LLM outage.
     * Returns {@code false} if processing stopped early.
     */
    private boolean judgeAndSubmitDecisions(TagDedupeUserWorkerTaskDTO task,
                                            UUID libraryId,
                                            List<DescriptionTagCandidate> batchCandidates,
                                            TagVocabulary vocabulary,
                                            PreparedBatch preparedBatch,
                                            Map<String, Set<String>> tagNamesByCategory,
                                            Progress progress) {
        List<TagDedupeDecision> decisionsToSubmit = new ArrayList<>();
        for (DescriptionTagCandidate candidate : batchCandidates) {
            if (Thread.currentThread().isInterrupted()) {
                log.warn("Task thread interrupted for task {}", task.getId());
                sendDecisionsAndClear(libraryId, decisionsToSubmit, vocabulary.commonDescriptionNames());
                saveProgress(task.getId(), progress);
                return false;
            }
            TagDedupeDecision candidateDecision;
            try {
                CleanedTagNames cleanedCandidate = preparedBatch.cleanedNamesByCandidate().get(candidate.name());
                candidateDecision = decideCandidate(candidate, cleanedCandidate, vocabulary, preparedBatch.embeddingsByName(), tagNamesByCategory);
            } catch (LlmUnavailableException e) {
                log.warn("Task {}: the LLM went away after {} names: {}", task.getId(), progress.checked, e.getMessage());
                progress.log("Waiting for the LLM, it went away: " + e.getMessage());
                sendDecisionsAndClear(libraryId, decisionsToSubmit, vocabulary.commonDescriptionNames());
                saveProgress(task.getId(), progress);
                rescheduleTask(task, "LLM not reachable", RETRY_LATER);
                return false;
            }
            progress.log("'" + candidate.name() + "' (" + candidate.books() + " books): " + describeDecision(candidateDecision, vocabulary.displayNameByTagId()));
            progress.checked++;
            if (candidateDecision.autoApply()) progress.applied++;
            else if (candidateDecision.tagId() != null) progress.review++;
            saveProgressIfDue(task.getId(), progress);
            decisionsToSubmit.add(candidateDecision);
            if (decisionsToSubmit.size() >= SEND_EVERY) {
                sendDecisionsAndClear(libraryId, decisionsToSubmit, vocabulary.commonDescriptionNames());
            }
        }
        sendDecisionsAndClear(libraryId, decisionsToSubmit, vocabulary.commonDescriptionNames());
        return true;
    }

    private TagDedupeDecision decideCandidate(DescriptionTagCandidate candidate,
                                              CleanedTagNames cleanedCandidate,
                                              TagVocabulary vocabulary,
                                              Map<String, float[]> embeddingsByName,
                                              Map<String, Set<String>> tagNamesByCategory) {
        List<TagShortlister.NamedTag> expandedExistingTagNames = vocabulary.expandedTagNames();
        TagDedupeDecision candidateDecision = decider.decide(candidate, cleanedCandidate,
                cleanedName -> shortlister.shortlist(new DescriptionTagCandidate(cleanedName, candidate.books()), expandedExistingTagNames, embeddingsByName));

        // If no existing tag matched a single cleaned name, compare against more common description names
        // so storage can promote the more common spelling into a new tag.
        if (candidateDecision.tagId() == null && cleanedCandidate.names().size() == 1) {
            candidateDecision = decideAgainstMoreCommonNames(candidate, cleanedCandidate, candidateDecision, vocabulary.commonDescriptionNames(), embeddingsByName, tagNamesByCategory);
        }
        // For multi-tag splits, pick categories for any additional tags that do not exist yet.
        if (candidateDecision.tagId() != null && !candidateDecision.otherTagNames().isEmpty()) {
            candidateDecision = candidateDecision.withOtherTagCategories(
                    chooseCategoriesForNewTags(candidateDecision.otherTagNames(), expandedExistingTagNames, tagNamesByCategory));
        }
        candidateDecision = downgradeLowConfidenceToNoMatch(candidateDecision);

        // Last-resort review-only suggestion pass; runs after downgrading weak matches so they still get a picker check.
        if (candidateDecision.tagId() == null && cleanedCandidate.names().size() == 1) {
            String singleCleanedName = cleanedCandidate.names().getFirst();
            TagDedupeDecision unmatchedDecision = candidateDecision;
            candidateDecision = picker.pick(singleCleanedName, hints.shortlist(new DescriptionTagCandidate(singleCleanedName, candidate.books()), expandedExistingTagNames, embeddingsByName))
                    .map(pickedEntry -> decider.suggest(candidate, singleCleanedName, pickedEntry, unmatchedDecision))
                    .orElse(unmatchedDecision);
        }
        return candidateDecision;
    }

    private record TagVocabulary(List<TagShortlister.NamedTag> expandedTagNames,
                                 CommonNames commonDescriptionNames,
                                 Map<UUID, String> displayNameByTagId) {
    }

    private record PreparedBatch(Map<String, CleanedTagNames> cleanedNamesByCandidate,
                                 Map<String, float[]> embeddingsByName) {
    }

    private static String describeDecision(TagDedupeDecision decision, Map<UUID, String> namesById) {
        if (decision.tagId() == null) {
            return "no match: " + decision.reason();
        }
        String target = namesById.getOrDefault(decision.tagId(), String.valueOf(decision.tagId()));
        String what = !decision.otherTagNames().isEmpty() ? "split into '" + String.join("', '", concat(List.of(target), decision.otherTagNames())) + "'"
                : (TagDedupeDecision.VERDICT_IMPLIES.equals(decision.verdict()) ? "a kind of '" : "alias of '") + target + "'";
        return String.format("%s, %s (%.2f): %s", what, decision.autoApply() ? "applied" : "to review", decision.confidence(), decision.reason());
    }

    private TagDedupeDecision downgradeLowConfidenceToNoMatch(TagDedupeDecision decision) {
        if (decision.autoApply() || decision.tagId() == null || decision.confidence() >= reviewMinConfidence) {
            return decision;
        }
        return new TagDedupeDecision(decision.candidateName(), decision.books(), null, TagDedupeDecision.VERDICT_NO_MATCH, decision.confidence(),
                decision.reason() + " (not sure enough to ask)", false, decision.suggestedName(), List.of());
    }

    private Map<String, float[]> embedCandidatesAndTags(List<DescriptionTagCandidate> candidates, List<TagShortlister.NamedTag> names) {
        Set<String> texts = new LinkedHashSet<>();
        candidates.forEach(candidate -> texts.add(candidate.name()));
        names.forEach(name -> texts.add(name.name()));

        Map<String, float[]> vectors = new HashMap<>();
        populateEmbeddings(vectors, texts);
        return vectors;
    }

    private void populateEmbeddings(Map<String, float[]> vectors, Collection<String> texts) {
        List<String> missing = new ArrayList<>();
        for (String text : texts) {
            float[] cached = embeddings.getIfPresent(embedModel + '\u0000' + text);
            if (cached != null) vectors.put(text, cached);
            else missing.add(text);
        }
        for (int i = 0; i < missing.size(); i += EMBED_BATCH) {
            List<String> batch = missing.subList(i, Math.min(i + EMBED_BATCH, missing.size()));
            List<float[]> batchVectors = llm.embed(batch);
            for (int j = 0; j < batch.size(); j++) {
                vectors.put(batch.get(j), batchVectors.get(j));
                embeddings.put(embedModel + '\u0000' + batch.get(j), batchVectors.get(j));
            }
        }
    }

    /** Common unmatched description names wrapped as synthetic tags with deterministic IDs. */
    private record CommonNames(List<TagShortlister.NamedTag> names, Map<UUID, String> nameById, Map<String, Long> booksByName) {

        static CommonNames of(List<org.openapitools.model.DescriptionTagCandidate> common) {
            List<TagShortlister.NamedTag> names = new ArrayList<>();
            Map<UUID, String> nameById = new HashMap<>();
            Map<String, Long> booksByName = new HashMap<>();
            for (var name : common == null ? List.<org.openapitools.model.DescriptionTagCandidate>of() : common) {
                if (name.getName() == null) continue;
                UUID id = UUID.nameUUIDFromBytes(("description name " + name.getName()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                names.add(new TagShortlister.NamedTag(name.getName(), new ExistingTag(id, name.getName(), name.getName(), List.of(), null)));
                nameById.put(id, name.getName());
                booksByName.put(name.getName(), name.getBooks() == null ? 0 : name.getBooks());
            }
            return new CommonNames(names, nameById, booksByName);
        }

        List<TagShortlister.NamedTag> asNamedTags() {
            return names;
        }

        /** Names on more books than {@code candidate} (alphabetical tie-breaker) to avoid mutual matches. */
        List<TagShortlister.NamedTag> moreCommonThan(DescriptionTagCandidate candidate) {
            return names.stream()
                    .filter(name -> {
                        long books = booksByName.get(name.name());
                        return books > candidate.books() || (books == candidate.books() && name.name().compareTo(candidate.name()) < 0);
                    })
                    .toList();
        }
    }

    /** Matches a candidate against more common description names; storage creates the target tag if applied. */
    private TagDedupeDecision decideAgainstMoreCommonNames(DescriptionTagCandidate candidate, CleanedTagNames cleaned, TagDedupeDecision noMatch, CommonNames commonNames,
                                                  Map<String, float[]> vectors, Map<String, Set<String>> tagsByCategory) {
        List<TagShortlister.NamedTag> moreCommon = commonNames.moreCommonThan(candidate);
        if (moreCommon.isEmpty()) {
            return noMatch;
        }
        TagDedupeDecision byName = decider.decide(candidate, cleaned, name -> shortlister.shortlist(new DescriptionTagCandidate(name, candidate.books()), moreCommon, vectors));
        // Only suggest merging two description names when they are likely the exact same tag.
        if (byName.tagId() == null || !TagDedupeDecision.VERDICT_ALIAS.equals(byName.verdict()) || byName.confidence() < autoApplyConfidence) {
            return noMatch;
        }
        // Clean the target name so it becomes a valid tag (never a non-tag phrase).
        CleanedTagNames target = cleaner.clean(commonNames.nameById().get(byName.tagId()), List.of());
        if (target.names().size() != 1) {
            return noMatch;
        }
        String category = chooseCategoryForNewTag(target.names().getFirst(), tagsByCategory);
        return new TagDedupeDecision(byName.candidateName(), byName.books(), byName.tagId(), byName.verdict(), byName.confidence(), byName.reason(),
                byName.autoApply() && target.sure(), target.names().getFirst(), List.of(), Map.of(), category);
    }

    /** Picks a category and records it in {@code tagsByCategory} for later tags in this run. */
    private String chooseCategoryForNewTag(String tagName, Map<String, Set<String>> tagsByCategory) {
        String category = categorizer.categorize(tagName, tagsByCategory);
        tagsByCategory.computeIfAbsent(category, name -> new LinkedHashSet<>());
        return category;
    }

    private Map<String, String> chooseCategoriesForNewTags(List<String> tagNames, List<TagShortlister.NamedTag> existing, Map<String, Set<String>> tagsByCategory) {
        Map<String, String> categories = new HashMap<>();
        for (String tagName : tagNames) {
            if (existing.stream().noneMatch(tag -> tag.name().equals(tagName))) {
                categories.put(tagName, chooseCategoryForNewTag(tagName, tagsByCategory));
            }
        }
        return categories;
    }

    private List<String> findHintTagNames(DescriptionTagCandidate candidate, List<TagShortlister.NamedTag> names, Map<String, float[]> vectors) {
        return hints.shortlist(candidate, names, vectors).stream().map(entry -> entry.tag().normalizedName()).filter(Objects::nonNull).distinct().toList();
    }

    private static <T> List<T> concat(List<T> first, List<T> second) {
        List<T> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private void sendDecisionsAndClear(UUID libraryId, List<TagDedupeDecision> decisions, CommonNames commonNames) {
        if (decisions.isEmpty()) {
            return;
        }
        List<TagDedupeDecisionRequest> requests = decisions.stream().map(decision -> toRequest(decision, commonNames)).toList();
        if (storageClient.tagDedupeV1RestControllerRecordDecisions(libraryId, requests).getStatusCode().value() == 404) {
            throw new IllegalStateException("Storage found no library " + libraryId + " to record the answers in");
        }
        decisions.clear();
    }

    private TagDedupeDecisionRequest toRequest(TagDedupeDecision decision, CommonNames commonNames) {
        TagDedupeDecisionRequest request = new TagDedupeDecisionRequest();
        request.setCandidateName(decision.candidateName());
        String matchedName = commonNames.nameById().get(decision.tagId());
        request.setTagId(matchedName == null ? decision.tagId() : null);
        request.setMatchedName(matchedName == null ? null : decision.suggestedName()); // Use cleaned name from decideAgainstMoreCommonNames.
        request.setVerdict(TagDedupeDecisionRequest.VerdictEnum.fromValue(decision.verdict()));
        request.setConfidence(decision.confidence());
        request.setReason(decision.reason());
        request.setModel(llm.chatModel());
        request.setAutoApply(decision.autoApply());
        request.setSuggestedName(decision.suggestedName());
        request.setOtherTagNames(decision.otherTagNames());
        request.setOtherTagCategories(decision.otherTagCategories());
        request.setSuggestedCategory(decision.suggestedCategory());
        request.setBooks(decision.books());
        return request;
    }

    private static final class Progress {
        private int checked, applied, review;
        private final StringBuilder unsavedLog = new StringBuilder();
        private Instant savedAt = Instant.now();

        private void log(String line) {
            unsavedLog.append(Instant.now().truncatedTo(ChronoUnit.SECONDS)).append(' ').append(line).append('\n');
        }
    }

    private void saveProgressIfDue(UUID taskId, Progress progress) {
        if (Duration.between(progress.savedAt, Instant.now()).compareTo(SAVE_PROGRESS_EVERY) >= 0) {
            saveProgress(taskId, progress);
        }
    }

    /** Flushes counters and unsaved log lines (must run before succeedTask, which reloads the task). */
    private void saveProgress(UUID taskId, Progress progress) {
        asyncUtils.runInTransaction(() -> internalFindById(taskId).ifPresent(current -> {
            current.setCandidatesChecked(progress.checked);
            current.setAliasesApplied(progress.applied);
            current.setSentToReview(progress.review);
            current.setLog((current.getLog() == null ? "" : current.getLog()) + progress.unsavedLog);
            truncateTaskData(current);
            internalPutById(taskId, current);
        }));
        progress.unsavedLog.setLength(0);
        progress.savedAt = Instant.now();
    }

    @Override
    protected int getMaxLogLength() {
        return MAX_LOG_LENGTH;
    }

    @Override
    protected int getMaxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    @Override
    protected boolean isProcessingEnabled() {
        if (enabled && !llm.isConfigured() && notConfiguredLogged.compareAndSet(false, true)) {
            log.info("Tag dedupe tasks wait: no Ollama address is set (FURRIFY_OLLAMA_URL)");
        }
        return enabled && llm.isConfigured();
    }

    @Override
    protected long getTaskTimeoutSeconds() {
        return 6 * 60 * 60;
    }

    @Override
    protected void onTaskCancelledOnShutdown(TagDedupeUserWorkerTaskDTO task) {
    }
}
