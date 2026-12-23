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

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ws.furrify.core.security.annotation.ServiceClientOnlySecured;
import ws.furrify.storage.dto.tag.dedupe.TagDedupeWorkDTO;
import ws.furrify.storage.dto.tag.dedupe.request.TagDedupeDecisionRequest;
import ws.furrify.storage.service.tag.dedupe.TagDedupeEntityService;

import java.util.List;
import java.util.UUID;

/** Worker endpoints for fetching pending tag dedupe work and submitting decisions. */
@RestController
@RequestMapping("/v1/libraries/{libraryId}/tag-dedupe")
class TagDedupeV1RestController {

    private final TagDedupeEntityService tagDedupeEntityService;

    @Autowired
    TagDedupeV1RestController(TagDedupeEntityService tagDedupeEntityService) {
        this.tagDedupeEntityService = tagDedupeEntityService;
    }

    @GetMapping("/work")
    @ServiceClientOnlySecured
    public TagDedupeWorkDTO work(@PathVariable UUID libraryId, @RequestParam(defaultValue = "300") int limit) {
        return tagDedupeEntityService.getPendingWork(libraryId, Math.clamp(limit, 1, 2000));
    }

    @PostMapping("/decisions")
    @ServiceClientOnlySecured
    public int recordDecisions(@PathVariable UUID libraryId, @Valid @RequestBody List<TagDedupeDecisionRequest> decisions) {
        return tagDedupeEntityService.recordDecisions(libraryId, decisions);
    }
}
