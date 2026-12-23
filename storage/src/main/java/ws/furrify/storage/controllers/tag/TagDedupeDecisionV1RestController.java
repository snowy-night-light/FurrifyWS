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
package ws.furrify.storage.controllers.tag;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ws.furrify.core.controller.BaseEntityRestController;
import ws.furrify.core.entity.request.BaseRequestMapper;
import ws.furrify.core.exception.ServiceLogicException;
import ws.furrify.core.service.BaseEntityCrudService;
import ws.furrify.core.utils.EntitySpecUtils;
import ws.furrify.storage.domain.tag.dedupe.TagDedupeDecision;
import ws.furrify.storage.dto.tag.dedupe.TagDedupeDecisionDTO;
import ws.furrify.core.entity.request.EmptyCreateEntityRequestImpl;
import ws.furrify.storage.dto.tag.dedupe.request.PatchTagDedupeDecisionRequest;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Endpoints for listing and reviewing tag dedupe decisions (created only by the worker). */
@RestController
@RequestMapping("/v1/tags/dedupe-decisions")
class TagDedupeDecisionV1RestController extends BaseEntityRestController<TagDedupeDecision, TagDedupeDecisionDTO, EmptyCreateEntityRequestImpl<TagDedupeDecision, TagDedupeDecisionDTO>, PatchTagDedupeDecisionRequest> {

    @Autowired
    public TagDedupeDecisionV1RestController(BaseRequestMapper<TagDedupeDecision, TagDedupeDecisionDTO, EmptyCreateEntityRequestImpl<TagDedupeDecision, TagDedupeDecisionDTO>> requestDtoMapper,
                                             BaseEntityCrudService<TagDedupeDecision, TagDedupeDecisionDTO, PatchTagDedupeDecisionRequest> entityCrudService) {
        super(requestDtoMapper, entityCrudService);
    }

    @Override
    protected ResponseEntity<TagDedupeDecisionDTO> getById(UUID id) {
        return super.getById(id);
    }

    @Override
    protected Page<TagDedupeDecisionDTO> getAllPaged(@RequestHeader(required = false, name = EntitySpecUtils.SPEC_HEADER) String specBase64,
                                                     Pageable pageable) {
        return super.getAllPaged(specBase64, pageable);
    }

    @Override
    protected TagDedupeDecisionDTO save(EmptyCreateEntityRequestImpl<TagDedupeDecision, TagDedupeDecisionDTO> dto) {
        throw new ServiceLogicException("Tag dedupe decisions are made by the worker's tag dedupe task.");
    }

    @Override
    protected List<TagDedupeDecisionDTO> saveBulk(List<EmptyCreateEntityRequestImpl<TagDedupeDecision, TagDedupeDecisionDTO>> dtos) {
        throw new ServiceLogicException("Tag dedupe decisions are made by the worker's tag dedupe task.");
    }

    @Override
    protected TagDedupeDecisionDTO patch(@PathVariable UUID id, @RequestBody PatchTagDedupeDecisionRequest patchRequestDto) {
        return super.patch(id, patchRequestDto);
    }

    @Override
    protected List<TagDedupeDecisionDTO> patchBulk(@RequestBody Map<UUID, PatchTagDedupeDecisionRequest> patchRequestDtos) {
        return super.patchBulk(patchRequestDtos);
    }
}
