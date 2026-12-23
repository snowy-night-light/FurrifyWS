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
package ws.furrify.worker.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ws.furrify.core.entity.request.BaseRequestMapper;
import ws.furrify.core.security.annotation.ServiceClientOnlySecured;
import ws.furrify.core.utils.EntitySpecUtils;
import ws.furrify.worker.domain.worker.tag.TagDedupeUserWorkerTask;
import ws.furrify.worker.dto.worker.tag.TagDedupeUserWorkerTaskDTO;
import ws.furrify.worker.dto.worker.tag.request.CreateTagDedupeUserWorkerTaskRequest;
import ws.furrify.worker.dto.worker.tag.request.PatchTagDedupeUserWorkerTaskRequest;
import ws.furrify.worker.service.worker.UserWorkerTaskBaseEntityService;

import java.util.List;
import java.util.UUID;

// All of the methods need to be overridden for roles security to work here
@RestController
@RequestMapping("/v1/workers/user/tags/dedupe")
public class TagDedupeUserWorkerTaskV1RestController extends UserWorkerTaskBaseRestController<TagDedupeUserWorkerTask, TagDedupeUserWorkerTaskDTO, CreateTagDedupeUserWorkerTaskRequest, PatchTagDedupeUserWorkerTaskRequest> {

    @Autowired
    public TagDedupeUserWorkerTaskV1RestController(BaseRequestMapper<TagDedupeUserWorkerTask, TagDedupeUserWorkerTaskDTO, CreateTagDedupeUserWorkerTaskRequest> requestDtoMapper,
                                                            UserWorkerTaskBaseEntityService<TagDedupeUserWorkerTask, TagDedupeUserWorkerTaskDTO, PatchTagDedupeUserWorkerTaskRequest> entityCrudService) {
        super(requestDtoMapper, entityCrudService);
    }

    @Override
    @ServiceClientOnlySecured
    public void cancelBulk(@RequestBody List<UUID> ids) {
        super.cancelBulk(ids);
    }

    @Override
    @ServiceClientOnlySecured
    public void triggerExecution(@PathVariable UUID id) {
        super.triggerExecution(id);
    }

    @Override
    @ServiceClientOnlySecured
    public void cancel(@PathVariable UUID id) {
        super.cancel(id);
    }

    /** Allows authenticated users to read their own task logs while a run is in progress. */
    @Override
    protected ResponseEntity<TagDedupeUserWorkerTaskDTO> getById(UUID id) {
        return super.getById(id);
    }

    @Override
    protected Page<TagDedupeUserWorkerTaskDTO> getAllPaged(@RequestHeader(required = false, name = EntitySpecUtils.SPEC_HEADER) String specBase64,
                                                                    Pageable pageable) {
        return super.getAllPaged(specBase64, pageable);
    }

    @Override
    @ServiceClientOnlySecured
    protected TagDedupeUserWorkerTaskDTO save(CreateTagDedupeUserWorkerTaskRequest dto) {
        return super.save(dto);
    }

    @Override
    @ServiceClientOnlySecured
    protected TagDedupeUserWorkerTaskDTO patch(UUID id, PatchTagDedupeUserWorkerTaskRequest patchRequestDto) {
        return super.patch(id, patchRequestDto);
    }

    @Override
    @ServiceClientOnlySecured
    protected void delete(UUID id) {
        super.delete(id);
    }
}
