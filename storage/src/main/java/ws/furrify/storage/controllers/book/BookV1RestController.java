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
package ws.furrify.storage.controllers.book;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.*;
import ws.furrify.core.controller.BaseEntityRestController;
import ws.furrify.core.entity.request.BaseRequestMapper;
import ws.furrify.core.security.annotation.ServiceClientOnlySecured;
import ws.furrify.core.exception.Errors;
import ws.furrify.core.exception.UserNotAuthenticatedException;
import ws.furrify.core.service.BaseEntityCrudService;
import ws.furrify.core.utils.SecurityContextUtils;
import ws.furrify.storage.domain.book.Book;
import ws.furrify.storage.dto.book.BookDTO;
import ws.furrify.storage.dto.book.request.CreateBookRequest;
import ws.furrify.storage.dto.book.request.PatchBookRequest;
import ws.furrify.storage.dto.book.request.PutBookWorkerTaskRequest;
import ws.furrify.storage.dto.book.request.PutBookDescriptionTagsRequest;
import ws.furrify.storage.dto.book.DescriptionTagCandidateCountDTO;
import ws.furrify.storage.service.book.BookDescriptionTagService;
import ws.furrify.storage.service.book.BookEntityService;
import ws.furrify.storage.service.book.BookFileGenerationService;

import java.util.UUID;


@RestController
@RequestMapping("/v1/books")
class BookV1RestController extends BaseEntityRestController<Book, BookDTO, CreateBookRequest, PatchBookRequest> {

    private final BookFileGenerationService bookFileGenerationService;
    private final BookDescriptionTagService bookDescriptionTagService;
    private final BookEntityService bookEntityService;

    @Autowired
    public BookV1RestController(
            BaseRequestMapper<Book, BookDTO, CreateBookRequest> requestDtoMapper, 
            BaseEntityCrudService<Book, BookDTO, PatchBookRequest> entityCrudService, 
            BookFileGenerationService bookFileGenerationService,
            BookDescriptionTagService bookDescriptionTagService,
            BookEntityService bookEntityService) {
        super(requestDtoMapper, entityCrudService);
        this.bookFileGenerationService = bookFileGenerationService;
        this.bookDescriptionTagService = bookDescriptionTagService;
        this.bookEntityService = bookEntityService;
    }

    @PutMapping("/{id}/files/worker-task")
    @ServiceClientOnlySecured
    public void updateWorkerTaskInfo(@PathVariable UUID id, @RequestBody PutBookWorkerTaskRequest request) {
        bookFileGenerationService.updateWorkerTaskInfo(id, request.getFormatReferenceIds(), request.getActiveWorkerTaskId());
    }

    @PutMapping("/{id}/description-tags")
    @ServiceClientOnlySecured
    public void updateDescriptionTags(@PathVariable UUID id, @Valid @RequestBody PutBookDescriptionTagsRequest request) {
        bookDescriptionTagService.applyResult(id, request);
    }

    /** Returns the current user's unmatched description tag candidates, most common first. */
    @GetMapping("/description-tags/candidates")
    public Page<DescriptionTagCandidateCountDTO> descriptionTagCandidates(Pageable pageable) {
        UUID ownerId = SecurityContextUtils.getCurrentSubject()
                .orElseThrow(() -> new UserNotAuthenticatedException(Errors.USER_NOT_AUTHENTICATED.getErrorMessage()));
        return bookEntityService.findDescriptionTagCandidateCounts(ownerId, pageable)
                .map(candidate -> new DescriptionTagCandidateCountDTO(candidate.getName(), candidate.getBooks() != null ? candidate.getBooks() : 0));
    }
}
