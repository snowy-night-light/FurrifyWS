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
package ws.furrify.storage.service.tag.dedupe;

import lombok.extern.slf4j.Slf4j;
import org.openapitools.jackson.nullable.JsonNullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.core.entity.BaseEntityRepository;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.exception.Errors;
import ws.furrify.core.exception.ReferenceNotFoundException;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.service.BaseEntityCrudService;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.core.utils.SecurityContextUtils;
import ws.furrify.core.utils.TagNameNormalizer;
import ws.furrify.storage.domain.book.BookRepository;
import ws.furrify.storage.domain.library.Library;
import ws.furrify.storage.domain.library.LibraryRepository;
import ws.furrify.storage.domain.tag.Tag;
import ws.furrify.storage.domain.tag.TagRepository;
import ws.furrify.storage.domain.tag.alias.TagAlias;
import ws.furrify.storage.domain.tag.category.TagCategory;
import ws.furrify.storage.domain.tag.category.TagCategoryRepository;
import ws.furrify.storage.domain.tag.alias.TagAliasRepository;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecision;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecisionRepository;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeStatus;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeVerdict;
import ws.furrify.storage.dto.tag.TagDTO;
import ws.furrify.storage.dto.tag.alias.TagAliasDTO;
import ws.furrify.storage.dto.tag.dedupe.TagDedupeDecisionDTO;
import ws.furrify.storage.dto.tag.dedupe.TagDedupeWorkDTO;
import ws.furrify.storage.dto.tag.dedupe.request.PatchTagDedupeDecisionRequest;
import ws.furrify.storage.dto.tag.dedupe.request.TagDedupeDecisionRequest;
import ws.furrify.storage.dto.tag.category.TagCategoryDTO;
import ws.furrify.storage.dto.tag.implication.TagImplicationDTO;
import ws.furrify.storage.dto.library.LibraryDTO;
import ws.furrify.storage.service.book.BookDescriptionTagService;
import ws.furrify.storage.service.tag.TagAliasEntityService;
import ws.furrify.storage.service.tag.TagEntityService;
import ws.furrify.storage.service.tag.TagImplicationEntityService;
import ws.furrify.storage.shared.exception.StorageErrors;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Coordinates tag deduplication for libraries with {@code tagDedupeEnabled}: serves undecided description tag
 * candidates, records worker verdicts (auto-applying confident ones), and handles user review approvals.
 */
@Service
@Slf4j
public class TagDedupeEntityService extends BaseEntityCrudService<TagDedupeDecision, TagDedupeDecisionDTO, PatchTagDedupeDecisionRequest> {

    /** Default category name when none is provided. */
    private static final String OTHERS = "Others";
    private static final int MAX_CATEGORY_NAME = 64;

    private final TagDedupeDecisionRepository decisionRepository;
    private final BookRepository bookRepository;
    private final TagRepository tagRepository;
    private final TagAliasRepository tagAliasRepository;
    private final LibraryRepository libraryRepository;
    private final TagAliasEntityService tagAliasEntityService;
    private final BookDescriptionTagService bookDescriptionTagService;
    private final AsyncUtils asyncUtils;
    private final TagEntityService tagEntityService;
    private final TagImplicationEntityService tagImplicationEntityService;
    private final TagCategoryRepository tagCategoryRepository;
    private final Duration recheckAfter;
    private final int commonNames;

    @Autowired
    public TagDedupeEntityService(BaseEntityRepository<TagDedupeDecision> entityRepository,
                                  BaseDTOMapper<TagDedupeDecision, TagDedupeDecisionDTO, PatchTagDedupeDecisionRequest> dtoMapper,
                                  TagDedupeDecisionRepository decisionRepository, BookRepository bookRepository,
                                  TagRepository tagRepository, TagAliasRepository tagAliasRepository,
                                  LibraryRepository libraryRepository, TagCategoryRepository tagCategoryRepository,
                                  @Lazy TagAliasEntityService tagAliasEntityService,
                                  @Lazy BookDescriptionTagService bookDescriptionTagService, AsyncUtils asyncUtils,
                                  @Lazy TagEntityService tagEntityService, @Lazy TagImplicationEntityService tagImplicationEntityService,
                                  @Value("${furrify.tag-dedupe.recheck-after-days:30}") long recheckAfterDays,
                                  @Value("${furrify.tag-dedupe.common-names:2000}") int commonNames) {
        super(entityRepository, dtoMapper);
        this.decisionRepository = decisionRepository;
        this.bookRepository = bookRepository;
        this.tagRepository = tagRepository;
        this.tagAliasRepository = tagAliasRepository;
        this.libraryRepository = libraryRepository;
        this.tagCategoryRepository = tagCategoryRepository;
        this.tagAliasEntityService = tagAliasEntityService;
        this.bookDescriptionTagService = bookDescriptionTagService;
        this.asyncUtils = asyncUtils;
        this.tagEntityService = tagEntityService;
        this.tagImplicationEntityService = tagImplicationEntityService;
        this.recheckAfter = Duration.ofDays(recheckAfterDays);
        this.commonNames = commonNames;
    }

    // Re-check NO_MATCH decisions older than this cutoff.
    private ZonedDateTime recheckBefore() {
        return ZonedDateTime.now().minus(recheckAfter);
    }

    @Transactional(readOnly = true)
    public List<BookRepository.LibraryOwnerProjection> findLibrariesWithWork(int limit) {
        return bookRepository.findLibrariesWithUndecidedCandidates(recheckBefore(), Limit.of(limit));
    }

    /** Returns up to {@code limit} undecided candidates (most frequent first) and usable library tags. */
    @Transactional(readOnly = true)
    public TagDedupeWorkDTO getPendingWork(UUID libraryId, int limit) {
        Library library = findCallersLibraryOrThrow(libraryId);
        if (!Boolean.TRUE.equals(library.getTagDedupeEnabled())) {
            // Disabled after scheduling; let the task finish empty.
            log.info("Tag dedupe work for library {}: none, tag dedupe is turned off for it", libraryId);
            return new TagDedupeWorkDTO(libraryId, List.of(), List.of(), List.of(), List.of());
        }
        List<TagDedupeWorkDTO.DescriptionTagCandidate> candidates = bookRepository.findUndecidedCandidates(libraryId, recheckBefore(), Limit.of(limit))
                .stream()
                .map(candidate -> new TagDedupeWorkDTO.DescriptionTagCandidate(candidate.getName(), candidate.getBooks()))
                .toList();
        if (candidates.isEmpty()) {
            log.info("Tag dedupe work for library {}: none, every description tag name has a decision already", libraryId);
        }
        List<TagDedupeWorkDTO.ExistingTag> tags = candidates.isEmpty() ? List.of()
                : tagRepository.findUsableInLibrary(library.getOwnerId(), libraryId).stream()
                .map(tag -> new TagDedupeWorkDTO.ExistingTag(
                        tag.getId(),
                        tag.getName(),
                        tag.getNormalizedName() != null ? tag.getNormalizedName() : TagNameNormalizer.normalize(tag.getName()),
                        tag.getAliases() == null ? List.of() : tag.getAliases().stream()
                                .map(alias -> alias.getNormalizedAlias() != null ? alias.getNormalizedAlias() : TagNameNormalizer.normalize(alias.getAlias()))
                                .filter(Objects::nonNull)
                                .toList(),
                        tag.getCategory() != null ? tag.getCategory().getName() : null))
                .toList();
        List<TagDedupeWorkDTO.DescriptionTagCandidate> common = candidates.isEmpty() ? List.of()
                : bookRepository.findCommonCandidates(libraryId, Limit.of(commonNames)).stream()
                .map(name -> new TagDedupeWorkDTO.DescriptionTagCandidate(name.getName(), name.getBooks()))
                .toList();
        List<String> categories = candidates.isEmpty() ? List.of()
                : tagCategoryRepository.findUsableInLibrary(library.getOwnerId(), libraryId).stream().map(TagCategory::getName).toList();
        log.info("Tag dedupe work for library {}: sending {} names, {} tags and {} common names", libraryId, candidates.size(), tags.size(), common.size());
        return new TagDedupeWorkDTO(libraryId, candidates, tags, common, categories);
    }

    /** Records worker verdicts, skipping already-decided candidates except {@code NO_MATCH}. Returns count saved. */
    @Transactional
    public int recordDecisions(UUID libraryId, List<TagDedupeDecisionRequest> requests) {
        Library library = findCallersLibraryOrThrow(libraryId);
        if (!Boolean.TRUE.equals(library.getTagDedupeEnabled())) {
            log.info("Tag dedupe was turned off for library {} during a run: its {} answers are dropped", libraryId, requests.size());
            return 0;
        }
        // This endpoint is service-client-only and always acts on behalf of the library owner.
        UUID actingOwner = library.getOwnerId();
        int recorded = 0;
        for (TagDedupeDecisionRequest request : requests) {
            String candidate = TagNameNormalizer.normalize(request.getCandidateName());
            if (candidate == null || request.getVerdict() == null) {
                continue;
            }
            TagDedupeDecision decision = decisionRepository.findByLibraryAndCandidate(libraryId, candidate).orElse(null);
            if (decision != null && decision.getStatus() != TagDedupeStatus.NO_MATCH) {
                continue;
            }
            if (decision == null) {
                decision = new TagDedupeDecision();
                decision.setLibraryId(libraryId);
                decision.setCandidateName(candidate);
            }

            Tag tag = request.getTagId() != null ? findTagUsableInLibrary(request.getTagId(), library) : null;
            String matchedName = tag == null ? resolveMatchedCandidateName(candidate, request) : null;
            TagDedupeVerdict verdict = tag == null && matchedName == null ? TagDedupeVerdict.NO_MATCH : request.getVerdict();
            // Assign ownership to the library owner so it appears in their review queue even if a legacy tag had a mismatched owner.
            decision.setOwnerId(actingOwner);
            decision.setVerdict(verdict);
            decision.setTagId(tag != null ? tag.getId() : null);
            decision.setTagName(tag != null ? tag.getName() : matchedName);
            decision.setSuggestedName(TagNameNormalizer.normalize(request.getSuggestedName()));
            List<String> otherTagNames = verdict == TagDedupeVerdict.IMPLIES ? normalizeDistinctNames(request.getOtherTagNames()) : List.of();
            decision.setOtherTagNames(otherTagNames);
            decision.setOtherTagCategories(otherTagNames.isEmpty() ? null : request.getOtherTagCategories());
            decision.setSuggestedCategory(matchedName != null ? resolveCategoryName(request.getSuggestedCategory()) : null);
            decision.setConfidence(request.getConfidence());
            decision.setReason(truncate(request.getReason(), 500));
            decision.setModel(truncate(request.getModel(), 100));
            decision.setBooks(request.getBooks());

            if (verdict == TagDedupeVerdict.NO_MATCH) {
                decision.setStatus(TagDedupeStatus.NO_MATCH);
            } else if (matchedName != null && Boolean.TRUE.equals(request.getAutoApply())
                    && (tag = tryCreateTagAndApply(library, actingOwner, candidate, matchedName, decision)) != null) {
                decision.setStatus(TagDedupeStatus.APPLIED);
                decision.setTagId(tag.getId());
                decision.setTagName(tag.getName());
                log.info("Tag dedupe: '{}' is now an alias of the new tag '{}' in library {}", candidate, matchedName, libraryId);
            } else if (tag != null && Boolean.TRUE.equals(request.getAutoApply()) && tryApplyDecision(library, candidate, tag, decision)) {
                decision.setStatus(TagDedupeStatus.APPLIED);
                log.info("Tag dedupe: '{}' is now {} '{}' in library {}", candidate,
                        !otherTagNames.isEmpty() ? "split into " + otherTagNames + " and"
                                : verdict == TagDedupeVerdict.IMPLIES ? "a tag that is a kind of" : "an alias of", tag.getName(), libraryId);
            } else {
                decision.setStatus(TagDedupeStatus.PENDING_REVIEW);
            }
            decisionRepository.save(decision);
            recorded++;
        }
        return recorded;
    }

    /** Applies user review actions: {@code APPROVED} creates the alias, implication, or split tags; {@code REJECTED} closes it. */
    @Override
    @Transactional
    protected TagDedupeDecisionDTO handlePatch(UUID id, PatchTagDedupeDecisionRequest patchDto) {
        TagDedupeDecisionDTO current = getById(id);
        UUID tagId = patchDto.getTagId().isPresent() ? patchDto.getTagId().get() : current.getTagId();
        String tagName = current.getTagName();

        boolean approving = patchDto.getStatus().isPresent() && patchDto.getStatus().get() == TagDedupeStatus.APPROVED;
        if (!approving && (patchDto.getVerdict().isPresent() || patchDto.getName().isPresent() || patchDto.getOtherTagNames().isPresent()
                || patchDto.getReversed().isPresent())) {
            throw new ServiceLogicException("verdict, name, otherTagNames and reversed can only be set when approving a decision.");
        }
        if (patchDto.getStatus().isPresent()) {
            TagDedupeStatus status = patchDto.getStatus().get();
            if (status == TagDedupeStatus.APPROVED) {
                if (current.getStatus() == TagDedupeStatus.APPLIED) {
                    throw new ServiceLogicException("Decision " + id + " is applied already.");
                }
                boolean reversed = patchDto.getReversed().isPresent() && Boolean.TRUE.equals(patchDto.getReversed().get());
                if (reversed && patchDto.getVerdict().isPresent() && patchDto.getVerdict().get() != TagDedupeVerdict.IMPLIES) {
                    throw new ServiceLogicException("Only a kind of a tag can be reversed: leave verdict out.");
                }
                TagDedupeVerdict verdict = reversed ? TagDedupeVerdict.IMPLIES : resolveApprovedVerdict(patchDto, current);
                String chosenName = resolveApprovedTagName(patchDto);
                if (chosenName != null && verdict != TagDedupeVerdict.IMPLIES) {
                    if (tagId != null) {
                        throw new ServiceLogicException("An alias of an existing tag makes no tag to name: leave name out.");
                    }
                    if (chosenName.equals(current.getCandidateName())) {
                        throw new ServiceLogicException("'" + chosenName + "' can't be an alias of itself.");
                    }
                    tagName = chosenName;
                }
                if (tagId == null && tagName == null) {
                    throw new ServiceLogicException("Decision " + id + " has no tag to make '" + current.getCandidateName() + "' an alias of: set tagId.");
                }
                Library library = libraryRepository.findById(current.getLibraryId())
                        .orElseThrow(() -> new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(current.getLibraryId())));
                Tag tag;
                if (tagId != null) {
                    tag = findTagUsableInLibrary(tagId, library);
                    if (tag == null) {
                        throw new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(tagId));
                    }
                } else {
                    // Matched another candidate name; create it as a tag now.
                    UUID chosenCategoryId = patchDto.getCategoryId().isPresent() ? patchDto.getCategoryId().get() : null;
                    tag = findOrCreateTag(tagName, library, library.getOwnerId(), () -> chosenCategoryId != null ? chosenCategoryId
                            : findOrCreateCategory(current.getSuggestedCategory(), library, library.getOwnerId()).getId());
                    tagId = tag.getId();
                }
                String problem;
                if (verdict == TagDedupeVerdict.IMPLIES) {
                    List<String> otherTagNames = reversed ? List.of() : normalizeDistinctNames(patchDto.getOtherTagNames().isPresent()
                            ? patchDto.getOtherTagNames().get() : current.getOtherTagNames());
                    patchDto.setOtherTagNames(JsonNullable.of(otherTagNames));
                    if (!otherTagNames.isEmpty()) {
                        if (chosenName != null) {
                            throw new ServiceLogicException("A name of several tags makes no tag of its own: leave name out, or send otherTagNames [].");
                        }
                        problem = tryApplySplit(library, current.getCandidateName(), tag, otherTagNames, current.getOtherTagCategories(), library.getOwnerId());
                    } else {
                        if (chosenName == null) {
                            chosenName = suggestedNameIfDifferent(current.getSuggestedName(), tag);
                        }
                        problem = linkOrCreateImpliedTag(library, current.getCandidateName(), chosenName, tag, reversed);
                    }
                } else {
                    patchDto.setOtherTagNames(JsonNullable.of(List.of()));
                    problem = createOrVerifyAlias(library, current.getCandidateName(), tag) ? null
                            : "'" + current.getCandidateName() + "' is already an alias of another tag.";
                }
                if (problem != null) {
                    throw new ServiceLogicException(problem);
                }
                tagName = tag.getName();
                if (reversed) {
                    // Point the reversed decision to the resolved broader tag.
                    Tag broader = findUsableTagByNameOrAlias(chosenName != null ? chosenName : current.getCandidateName(), library, library.getOwnerId());
                    tagId = broader.getId();
                    tagName = broader.getName();
                    patchDto.setVerdict(JsonNullable.of(TagDedupeVerdict.ALIAS));
                }
                patchDto.setStatus(JsonNullable.of(TagDedupeStatus.APPLIED));
                patchDto.setTagId(JsonNullable.of(tagId));
            } else if (status != TagDedupeStatus.REJECTED) {
                throw new ServiceLogicException("A decision can only be APPROVED or REJECTED.");
            }
        }

        TagDedupeDecisionDTO patched = super.handlePatch(id, patchDto);
        patched.setTagName(tagName);
        return patched;
    }

    private static String suggestedNameIfDifferent(String suggestedName, Tag broader) {
        return suggestedName == null || suggestedName.equals(TagNameNormalizer.normalize(broader.getName())) ? null : suggestedName;
    }

    private static List<String> normalizeDistinctNames(List<String> names) {
        return names == null ? List.of()
                : names.stream().map(TagNameNormalizer::normalize).filter(Objects::nonNull).distinct().toList();
    }

    private Tag findUsableTagByNameOrAlias(String name, Library library, UUID ownerId) {
        return Stream.concat(
                        tagRepository.findUsableByNormalizedNames(ownerId, library.getId(), List.of(name)).stream(),
                        tagAliasRepository.findUsableByNormalizedAliases(ownerId, library.getId(), List.of(name)).stream().map(TagAlias::getTargetTag))
                .min(Comparator.comparing(tag -> !tag.getName().equals(name))) // Prefer exact name match
                .orElse(null);
    }

    private boolean isTagOrAliasNameTaken(String name) {
        return tagRepository.findByName(name).isPresent() || tagAliasRepository.findByAliasText(name).isPresent();
    }

    /** Prefers a library-usable tag matching the normalized name; falls back to any user's exact tag name. */
    private Optional<Tag> findUsableOrGlobalExactTag(String name, Library library, UUID ownerId) {
        return tagRepository.findUsableByNormalizedNames(ownerId, library.getId(), List.of(name)).stream()
                .min(Comparator.comparing(tag -> !tag.getName().equals(name))) // Prefer exact name match
                .or(() -> tagRepository.findByName(name));
    }

    private static TagDedupeVerdict resolveApprovedVerdict(PatchTagDedupeDecisionRequest patchDto, TagDedupeDecisionDTO current) {
        if (!patchDto.getVerdict().isPresent()) {
            return current.getVerdict();
        }
        TagDedupeVerdict verdict = patchDto.getVerdict().get();
        if (verdict != TagDedupeVerdict.ALIAS && verdict != TagDedupeVerdict.IMPLIES) {
            throw new ServiceLogicException("A decision can only be approved as ALIAS or IMPLIES.");
        }
        return verdict;
    }

    private static String resolveApprovedTagName(PatchTagDedupeDecisionRequest patchDto) {
        if (!patchDto.getName().isPresent()) {
            return null;
        }
        String name = TagNameNormalizer.normalize(patchDto.getName().get());
        if (name == null) {
            throw new ServiceLogicException("'" + patchDto.getName().get() + "' can't be a tag name.");
        }
        return name;
    }

    /** Returns a normalized {@code matchedName} (distinct from {@code candidate}) for ALIAS/IMPLIES, or null. */
    private static String resolveMatchedCandidateName(String candidate, TagDedupeDecisionRequest request) {
        String name = TagNameNormalizer.normalize(request.getMatchedName());
        boolean matches = request.getVerdict() == TagDedupeVerdict.ALIAS || request.getVerdict() == TagDedupeVerdict.IMPLIES;
        return matches && name != null && !name.equals(candidate) ? name : null;
    }

    /** Creates {@code name} as a new tag and applies {@code decision} to it; returns null if unavailable or not applied. */
    private Tag tryCreateTagAndApply(Library library, UUID ownerId, String candidate, String name, TagDedupeDecision decision) {
        Tag tag;
        try {
            tag = findOrCreateTag(name, library, ownerId,
                    () -> findOrCreateCategory(decision.getSuggestedCategory(), library, ownerId).getId());
        } catch (ServiceLogicException e) {
            return null;
        }
        return tryApplyDecision(library, candidate, tag, decision) ? tag : null;
    }

    private static String resolveCategoryName(String name) {
        return name == null || name.isBlank() || name.strip().length() > MAX_CATEGORY_NAME ? OTHERS : name.strip();
    }

    /** Reuses a usable category (case-insensitive) or creates one, appending library title/ID if taken globally. */
    private TagCategory findOrCreateCategory(String name, Library library, UUID ownerId) {
        String wanted = resolveCategoryName(name);
        List<TagCategory> usable = tagCategoryRepository.findUsableInLibrary(ownerId, library.getId());
        for (String possible : List.of(wanted, wanted + " (" + library.getTitle() + ")", wanted + " (" + library.getId() + ")")) {
            Optional<TagCategory> existing = usable.stream().filter(category -> category.getName().equalsIgnoreCase(possible)).findFirst();
            if (existing.isPresent()) {
                return existing.get();
            }
            if (possible.length() <= 255 && tagCategoryRepository.findByName(possible).isEmpty()) {
                return tagCategoryRepository.save(TagCategory.builder().name(possible).hexColor("#888888")
                        .library(library).ownerId(ownerId).build());
            }
        }
        throw new ServiceLogicException("No category name is free for '" + wanted + "' in library " + library.getId());
    }

    /** Reuses a usable tag/alias or creates a new tag in {@code library}; supplier runs only when creating. */
    private Tag findOrCreateTag(String name, Library library, UUID ownerId, Supplier<UUID> categoryId) {
        Tag existing = findUsableTagByNameOrAlias(name, library, ownerId);
        if (existing != null) {
            return existing;
        }
        if (isTagOrAliasNameTaken(name)) {
            throw new ServiceLogicException("'" + name + "' is already a tag, or an alias of one, that this library can't use (names are unique across all libraries): choose another name or tag.");
        }
        TagDTO created = tagEntityService.create(TagDTO.builder()
                .name(name)
                .category(TagCategoryDTO.builder().id(categoryId.get()).build())
                .library(LibraryDTO.builder().id(library.getId()).build())
                .ownerId(ownerId)
                .createdFromDescription(true)
                .build());
        return tagRepository.findById(created.getId())
                .orElseThrow(() -> new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(created.getId())));
    }

    private boolean tryApplyDecision(Library library, String candidate, Tag tag, TagDedupeDecision decision) {
        if (decision.getVerdict() != TagDedupeVerdict.IMPLIES) {
            return createOrVerifyAlias(library, candidate, tag);
        }
        if (!decision.getOtherTagNames().isEmpty()) {
            return tryApplySplit(library, candidate, tag, decision.getOtherTagNames(), decision.getOtherTagCategories(), library.getOwnerId()) == null;
        }
        return linkOrCreateImpliedTag(library, candidate, suggestedNameIfDifferent(decision.getSuggestedName(), tag), tag, false) == null;
    }

    /**
     * Promotes {@code candidate} to {@code tag} plus {@code otherTagNames}, creating missing tags.
     * Pre-checks global uniqueness to avoid partial writes. Returns an error message on conflict, or null on success.
     */
    private String tryApplySplit(Library library, String candidate, Tag tag, List<String> otherTagNames, Map<String, String> categories, UUID ownerId) {
        if (tagAliasRepository.findByAliasText(candidate).isPresent()) {
            return StorageErrors.TAG_DEDUPE_CANDIDATE_ALREADY_ALIAS.getErrorMessage(candidate);
        }
        Optional<Tag> existingCandidate = findUsableOrGlobalExactTag(candidate, library, ownerId);
        if (existingCandidate.isPresent()) {
            return StorageErrors.TAG_DEDUPE_CANDIDATE_ALREADY_TAG.getErrorMessage(candidate, existingCandidate.get().getName());
        }
        List<String> missing = otherTagNames.stream().filter(name -> findUsableTagByNameOrAlias(name, library, ownerId) == null).toList();
        Optional<String> taken = missing.stream().filter(this::isTagOrAliasNameTaken).findFirst();
        if (taken.isPresent()) {
            return StorageErrors.TAG_NAME_USED_IN_OTHER_LIBRARY.getErrorMessage(taken.get());
        }
        List<UUID> tagIds = new ArrayList<>(List.of(tag.getId()));
        for (String name : otherTagNames) {
            Tag other = missing.contains(name)
                    ? findOrCreateTag(name, library, ownerId,
                            () -> findOrCreateCategory(categories == null ? null : categories.get(name), library, ownerId).getId())
                    : findUsableTagByNameOrAlias(name, library, ownerId);
            tagIds.add(other.getId());
        }
        asyncUtils.runAsyncAfterCommitNoTransaction(() -> bookDescriptionTagService.replaceCandidateWithTags(ownerId, candidate, tagIds));
        return null;
    }

    /**
     * Links {@code candidate} (or {@code chosenName}, aliasing {@code candidate} to it) with {@code tag};
     * {@code reversed} flips the implication direction. Pre-checks global uniqueness and cycles so a failure
     * returns an error message without rolling back the transaction.
     */
    private String linkOrCreateImpliedTag(Library library, String candidate, String chosenName, Tag tag, boolean reversed) {
        UUID ownerId = library.getOwnerId();
        String name = chosenName != null ? chosenName : candidate;
        Tag existing = findUsableTagByNameOrAlias(name, library, ownerId);
        Tag candidateTag = findUsableTagByNameOrAlias(candidate, library, ownerId);
        for (String wanted : List.of(name, candidate)) {
            if ((wanted.equals(name) ? existing : candidateTag) == null && isTagOrAliasNameTaken(wanted)) {
                return "'" + wanted + "' is already used in another library, and names are unique across all libraries.";
            }
        }
        if (candidateTag != null && (existing == null || !existing.getId().equals(candidateTag.getId()))) {
            return "'" + candidate + "' already means the tag '" + candidateTag.getName() + "', so it can't mean '" + name
                    + "' too: use the name '" + candidateTag.getName() + "'.";
        }
        UUID nameTagId;
        if (existing != null) {
            UUID existingId = existing.getId();
            if (existingId.equals(tag.getId())) {
                return "'" + name + "' already means the tag '" + tag.getName() + "', and a tag can't be a kind of itself.";
            }
            UUID narrower = reversed ? tag.getId() : existingId;
            UUID broader = reversed ? existingId : tag.getId();
            if (!tagImplicationEntityService.isLinked(narrower, broader)
                    && !tagImplicationEntityService.canLink(ownerId, narrower, broader)) {
                Tag narrowerTag = reversed ? tag : existing;
                Tag broaderTag = reversed ? existing : tag;
                return "'" + broaderTag.getName() + "' is already a kind of '" + narrowerTag.getName() + "', so it can't be the other way around too.";
            }
            nameTagId = existingId;
        } else {
            TagDTO created = tagEntityService.create(TagDTO.builder()
                    .name(name)
                    .category(TagCategoryDTO.builder().id(tag.getCategory().getId()).build())
                    .library(LibraryDTO.builder().id(library.getId()).build())
                    .ownerId(ownerId)
                    .createdFromDescription(true)
                    .build());
            nameTagId = created.getId();
        }
        UUID narrower = reversed ? tag.getId() : nameTagId;
        UUID broader = reversed ? nameTagId : tag.getId();
        if (!tagImplicationEntityService.isLinked(narrower, broader)) {
            tagImplicationEntityService.create(TagImplicationDTO.builder()
                    .narrowerTag(TagDTO.builder().id(narrower).build())
                    .broaderTag(TagDTO.builder().id(broader).build())
                    .ownerId(ownerId)
                    .build());
        }
        if (candidateTag == null && !name.equals(candidate)) {
            createOrVerifyAlias(library, candidate, tagRepository.findById(nameTagId).orElseThrow());
        }
        return null;
    }

    /** Returns true if {@code candidate} now aliases {@code tag}; checks first to avoid rolling back on conflicts. */
    private boolean createOrVerifyAlias(Library library, String candidate, Tag tag) {
        if (candidate.equals(tag.getName()) || candidate.equals(TagNameNormalizer.normalize(tag.getName()))) {
            return true;
        }
        Optional<TagAlias> existing = tagAliasRepository.findByAliasText(candidate);
        if (existing.isPresent()) {
            return existing.get().getTargetTag().getId().equals(tag.getId());
        }
        TagAliasDTO alias = TagAliasDTO.builder()
                .alias(candidate)
                .targetTag(TagDTO.builder().id(tag.getId()).build())
                .ownerId(library.getOwnerId())
                .build();
        tagAliasEntityService.create(alias);
        return true;
    }

    private Tag findTagUsableInLibrary(UUID tagId, Library library) {
        return tagRepository.findById(tagId)
                .filter(tag -> tag.getLibrary() != null
                        ? tag.getLibrary().getId().equals(library.getId())
                        : tag.getOwnerId().equals(library.getOwnerId()))
                .orElse(null);
    }

    /** Service tokens may access any library; users may only access their own. */
    private Library findCallersLibraryOrThrow(UUID libraryId) {
        UUID caller = SecurityContextUtils.isServiceToken() ? null : SecurityContextUtils.getCurrentSubject().orElse(null);
        Library library = libraryRepository.findById(libraryId)
                .orElseThrow(() -> {
                    log.warn("Tag dedupe for library {}: there is no such library", libraryId);
                    return new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(libraryId));
                });
        if (caller != null && !library.getOwnerId().equals(caller)) {
            log.warn("Tag dedupe for library {}: asked for user {}, but the library is owned by {}", libraryId, caller, library.getOwnerId());
            throw new ReferenceNotFoundException(Errors.NO_RECORD_FOUND.getErrorMessage(libraryId));
        }
        return library;
    }

    private static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }
}
