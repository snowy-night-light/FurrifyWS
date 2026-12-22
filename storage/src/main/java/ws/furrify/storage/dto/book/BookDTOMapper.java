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
package ws.furrify.storage.dto.book;

import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import ws.furrify.core.entity.dto.BaseDTOMapper;
import ws.furrify.core.model.CycleAvoidingMappingContext;
import ws.furrify.storage.domain.book.Book;
import ws.furrify.storage.dto.artist.ArtistDTOMapper;
import ws.furrify.storage.dto.book.chapter.BookChapterDTOMapper;
import ws.furrify.storage.dto.book.request.PatchBookRequest;
import ws.furrify.storage.dto.library.LibraryDTOMapper;
import ws.furrify.storage.dto.source.SourceDTOMapper;
import ws.furrify.storage.dto.tag.TagDTOMapper;

@Mapper(
        config = BaseDTOMapper.class,
        uses = {BookChapterDTOMapper.class, LibraryDTOMapper.class, TagDTOMapper.class, ArtistDTOMapper.class, SourceDTOMapper.class}
)
public interface BookDTOMapper extends BaseDTOMapper<Book, BookDTO, PatchBookRequest> {

    @Override
    @Mapping(target = "chapters", ignore = true)
    BookDTO toDto(Book entity, @Context CycleAvoidingMappingContext context);

    // Extraction state is managed by the backend and must not be set from DTOs.
    @Override
    @Mapping(target = "needsDescriptionTagExtraction", ignore = true)
    @Mapping(target = "activeDescriptionTagTaskId", ignore = true)
    @Mapping(target = "descriptionTagExtractionFailed", ignore = true)
    @Mapping(target = "descriptionTagsExtractedAt", ignore = true)
    Book toEntity(BookDTO dto, @Context CycleAvoidingMappingContext context);

    @Override
    @Mapping(target = "needsDescriptionTagExtraction", ignore = true)
    @Mapping(target = "activeDescriptionTagTaskId", ignore = true)
    @Mapping(target = "descriptionTagExtractionFailed", ignore = true)
    @Mapping(target = "descriptionTagsExtractedAt", ignore = true)
    @Mapping(target = "impliedTags", ignore = true)
    void putEntity(@MappingTarget Book source, BookDTO putDto, @Context CycleAvoidingMappingContext context);
}