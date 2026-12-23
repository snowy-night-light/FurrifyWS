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
package ws.furrify.storage.service.tag;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.core.entity.BaseEntityRepository;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.service.BaseEntityCrudService;
import ws.furrify.core.utils.AsyncUtils;
import ws.furrify.storage.domain.tag.implication.TagImplication;
import ws.furrify.storage.domain.tag.implication.TagImplicationRepository;
import ws.furrify.storage.dto.tag.implication.TagImplicationDTO;
import ws.furrify.core.entity.request.EmptyPatchEntityRequestImpl;
import ws.furrify.storage.service.book.BookImpliedTagService;

import java.util.*;

/** Manages tag implication links (narrower -> broader), rejecting self-links, duplicates, and cycles. */
@Service
public class TagImplicationEntityService extends BaseEntityCrudService<TagImplication, TagImplicationDTO, EmptyPatchEntityRequestImpl<TagImplication, TagImplicationDTO>> {

    private final TagEntityService tagEntityService;
    private final TagImplicationRepository tagImplicationRepository;
    private final BookImpliedTagService bookImpliedTagService;
    private final AsyncUtils asyncUtils;

    @Autowired
    public TagImplicationEntityService(BaseEntityRepository<TagImplication> entityRepository,
                                       BaseDTOMapper<TagImplication, TagImplicationDTO, EmptyPatchEntityRequestImpl<TagImplication, TagImplicationDTO>> dtoMapper,
                                       @Lazy TagEntityService tagEntityService, TagImplicationRepository tagImplicationRepository,
                                       @Lazy BookImpliedTagService bookImpliedTagService, AsyncUtils asyncUtils) {
        super(entityRepository, dtoMapper);
        this.tagEntityService = tagEntityService;
        this.tagImplicationRepository = tagImplicationRepository;
        this.bookImpliedTagService = bookImpliedTagService;
        this.asyncUtils = asyncUtils;
    }

    @Override
    @Transactional
    public TagImplicationDTO create(TagImplicationDTO dto) {
        TagImplicationDTO created = super.create(dto);
        refreshImpliedTagsAfterCommit(List.of(created.getNarrowerTag().getId()));
        return created;
    }

    @Override
    @Transactional
    public List<TagImplicationDTO> createBulk(List<TagImplicationDTO> dtos) {
        List<TagImplicationDTO> created = super.createBulk(dtos);
        refreshImpliedTagsAfterCommit(created.stream().map(link -> link.getNarrowerTag().getId()).toList());
        return created;
    }

    @Override
    protected TagImplicationDTO handleCreate(TagImplicationDTO dto) {
        super.handleInternalReference(dto, TagImplicationDTO::getNarrowerTag, TagImplicationDTO::setNarrowerTag, tagEntityService);
        super.handleInternalReference(dto, TagImplicationDTO::getBroaderTag, TagImplicationDTO::setBroaderTag, tagEntityService);
        UUID narrower = dto.getNarrowerTag().getId();
        UUID broader = dto.getBroaderTag().getId();
        if (narrower.equals(broader)) {
            throw new ServiceLogicException("A tag can't be a kind of itself.");
        }
        if (isLinked(narrower, broader)) {
            throw new ServiceLogicException("'" + dto.getNarrowerTag().getName() + "' is a kind of '" + dto.getBroaderTag().getName() + "' already.");
        }
        if (hasImplicationPath(dto.getNarrowerTag().getOwnerId(), broader, narrower)) {
            throw new ServiceLogicException("'" + dto.getBroaderTag().getName() + "' is a kind of '" + dto.getNarrowerTag().getName() + "' already: the link would make a loop.");
        }
        return super.handleCreate(dto);
    }

    @Override
    protected TagImplicationDTO handlePatch(UUID id, EmptyPatchEntityRequestImpl<TagImplication, TagImplicationDTO> patchDto) {
        throw new ServiceLogicException("A tag implication can't be changed: delete it and create another.");
    }

    @Override
    @Transactional
    protected Optional<TagImplicationDTO> handleDelete(UUID id) {
        Optional<TagImplicationDTO> link = super.handleDelete(id);
        link.ifPresent(found -> refreshImpliedTagsAfterCommit(List.of(found.getNarrowerTag().getId())));
        return link;
    }

    public boolean isLinked(UUID narrower, UUID broader) {
        return tagImplicationRepository.existsByNarrowerTagIdAndBroaderTagId(narrower, broader);
    }

    /** Returns true if linking {@code narrower} to {@code broader} would not create a self-link, duplicate, or cycle. */
    public boolean canLink(UUID ownerId, UUID narrower, UUID broader) {
        return !narrower.equals(broader) && !isLinked(narrower, broader) && !hasImplicationPath(ownerId, broader, narrower);
    }

    private boolean hasImplicationPath(UUID ownerId, UUID tag, UUID broader) {
        Map<UUID, Set<UUID>> links = new HashMap<>();

        tagImplicationRepository.findLinksOfOwner(ownerId)
                .forEach(link -> links.computeIfAbsent(link.getNarrowerTagId(), id -> new HashSet<>()).add(link.getBroaderTagId()));

        Set<UUID> seen = new HashSet<>();
        Deque<UUID> toFollow = new ArrayDeque<>(List.of(tag));

        while (!toFollow.isEmpty()) {
            UUID current = toFollow.pop();
            if (current.equals(broader)) return true;
            if (seen.add(current)) toFollow.addAll(links.getOrDefault(current, Set.of()));
        }
        return false;
    }

    private void refreshImpliedTagsAfterCommit(List<UUID> narrowerTagIds) {
        List<UUID> tags = List.copyOf(narrowerTagIds);
        asyncUtils.runAsyncAfterCommitNoTransaction(() -> bookImpliedTagService.refreshImpliedTagsOfBooksWithTags(tags));
    }
}
