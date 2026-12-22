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
package ws.furrify.storage.service.book;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ws.furrify.storage.domain.book.Book;
import ws.furrify.storage.domain.book.BookRepository;
import ws.furrify.storage.domain.tag.Tag;
import ws.furrify.storage.domain.tag.TagRepository;
import ws.furrify.storage.domain.tag.implication.TagImplicationRepository;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Computes a book's implied tags by following {@code TagImplication} chains from its own tags and
 * description tags.
 */
@Service
@Slf4j
public class BookImpliedTagService {

    private static final int BOOK_CHUNK = 200;

    private final BookRepository bookRepository;
    private final TagRepository tagRepository;
    private final TagImplicationRepository tagImplicationRepository;

    public BookImpliedTagService(BookRepository bookRepository, TagRepository tagRepository, TagImplicationRepository tagImplicationRepository) {
        this.bookRepository = bookRepository;
        this.tagRepository = tagRepository;
        this.tagImplicationRepository = tagImplicationRepository;
    }

    /** Updates {@code book}'s implied tags in memory; the caller saves it. */
    public void refreshImpliedTags(Book book) {
        refreshImpliedTags(book, broaderTagsByNarrower(book.getOwnerId()));
    }

    @Transactional
    public void refreshImpliedTagsOfBooks(Collection<UUID> bookIds) {
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(bookIds));

        Map<UUID, Map<UUID, Set<UUID>>> linksByOwner = new HashMap<>();

        for (int start = 0; start < ids.size(); start += BOOK_CHUNK) {
            List<Book> books = bookRepository.findAllById(ids.subList(start, Math.min(ids.size(), start + BOOK_CHUNK)));
            books.forEach(book -> refreshImpliedTags(book, linksByOwner.computeIfAbsent(book.getOwnerId(), this::broaderTagsByNarrower)));
            bookRepository.saveAll(books);
        }
    }

    /** Refreshes implied tags for all books referencing any of {@code tagIds} (own, description, or implied). */
    @Transactional
    public void refreshImpliedTagsOfBooksWithTags(Collection<UUID> tagIds) {
        if (tagIds.isEmpty()) return;
        List<UUID> bookIds = bookRepository.findIdsWithAnyTag(tagIds);
        refreshImpliedTagsOfBooks(bookIds);
        log.debug("Implied tags of {} books worked out again", bookIds.size());
    }

    /**
     * Recomputes {@code book.impliedTags} from its direct tags ({@code tags} and {@code descriptionTags}):
     * <ol>
     *     <li>Starts from all direct tag IDs on the book.</li>
     *     <li>Follows implication chains (for example, A &rarr; B &rarr; C) using a stack. Tags already
     *     directly on the book are skipped, and {@code impliedTagIds} also tracks visited tags so cycles
     *     cannot loop forever.</li>
     *     <li>Does nothing if the resulting IDs match the book's current implied tags; otherwise loads
     *     those tags and updates {@code book.impliedTags} in place.</li>
     * </ol>
     */
    private void refreshImpliedTags(Book book, Map<UUID, Set<UUID>> broaderTagIdsByNarrower) {
        Set<UUID> directTagIds = new HashSet<>();
        Stream.of(book.getTags(), book.getDescriptionTags())
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .forEach(tag -> directTagIds.add(tag.getId()));

        Set<UUID> impliedTagIds = new LinkedHashSet<>();
        Deque<UUID> tagIdsToExpand = new ArrayDeque<>(directTagIds);
        while (!tagIdsToExpand.isEmpty()) {
            UUID currentTagId = tagIdsToExpand.pop();
            for (UUID broaderTagId : broaderTagIdsByNarrower.getOrDefault(currentTagId, Set.of())) {
                if (!directTagIds.contains(broaderTagId) && impliedTagIds.add(broaderTagId)) {
                    // Follow implication chains; impliedTagIds also prevents infinite loops on cycles.
                    tagIdsToExpand.push(broaderTagId);
                }
            }
        }

        Set<UUID> existingImpliedTagIds = book.getImpliedTags() == null ? Set.of()
                : book.getImpliedTags().stream().map(Tag::getId).collect(Collectors.toSet());
        if (existingImpliedTagIds.equals(impliedTagIds)) {
            return;
        }
        List<Tag> resolvedImpliedTags = impliedTagIds.isEmpty()
                ? new ArrayList<>()
                : new ArrayList<>(tagRepository.findAllById(impliedTagIds));
        if (book.getImpliedTags() == null) {
            book.setImpliedTags(resolvedImpliedTags);
        } else {
            book.getImpliedTags().clear();
            book.getImpliedTags().addAll(resolvedImpliedTags);
        }
    }

    private Map<UUID, Set<UUID>> broaderTagsByNarrower(UUID ownerId) {
        Map<UUID, Set<UUID>> links = new HashMap<>();
        tagImplicationRepository.findLinksOfOwner(ownerId)
                .forEach(link -> links.computeIfAbsent(link.getNarrowerTagId(), id -> new HashSet<>()).add(link.getBroaderTagId()));
        return links;
    }
}
