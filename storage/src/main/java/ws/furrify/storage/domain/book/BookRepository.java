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
package ws.furrify.storage.domain.book;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import ws.furrify.core.entity.BaseEntityRepository;

import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface BookRepository extends BaseEntityRepository<Book> {

    /** Which of these attachments are a book's generated file (any book, any user). */
    @Query("SELECT DISTINCT VALUE(f) FROM Book b JOIN b.formatReferenceIds f WHERE VALUE(f) IN :attachmentIds")
    List<UUID> findReferencedFormatFiles(@org.springframework.data.repository.query.Param("attachmentIds") Collection<UUID> attachmentIds);

    interface BookActiveTaskProjection {
        UUID getId();
        UUID getOwnerId();
        UUID getActiveWorkerTaskId();
        Integer getGenerationRetryCount();
    }

    @Query("SELECT b.id FROM Book b WHERE b.needsBookFileGeneration = true AND (b.fileGenerationFailed = false OR b.fileGenerationFailed IS NULL)")
    List<UUID> findBookIdsNeedingGeneration(Pageable pageable);

    @Query("SELECT b.id AS id, b.ownerId AS ownerId, b.activeWorkerTaskId AS activeWorkerTaskId, b.generationRetryCount AS generationRetryCount FROM Book b WHERE b.activeWorkerTaskId IS NOT NULL")
    List<BookActiveTaskProjection> findBooksWithActiveWorkerTask(Pageable pageable);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.needsBookFileGeneration = false WHERE b.id = :bookId AND b.needsBookFileGeneration = true")
    int claimBookForGeneration(@Param("bookId") UUID bookId);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.generationRetryCount = COALESCE(b.generationRetryCount, 0) + 1 WHERE b.id = :bookId")
    int incrementGenerationRetryCount(@Param("bookId") UUID bookId);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.generationRetryCount = 0, b.fileGenerationFailed = false WHERE b.id = :bookId")
    int resetGenerationRetryCount(@Param("bookId") UUID bookId);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.fileGenerationFailed = true, b.activeWorkerTaskId = null, b.needsBookFileGeneration = false WHERE b.id = :bookId")
    int markFileGenerationFailed(@Param("bookId") UUID bookId);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.totalWordCount = :wordCount, b.needsBookFileGeneration = true, b.fileGenerationFailed = false, b.generationRetryCount = 0 WHERE b.id = :bookId")
    int updateTotalWordCountAndMarkNeedsGeneration(@Param("bookId") UUID bookId, @Param("wordCount") long wordCount);

    /**
     * Recompute the denormalised chapter count. A bulk update, so it writes the column even though entity
     * saves don't ({@code updatable = false}); COUNT is a Long, the column an Integer, hence the cast.
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.chaptersCount = CAST((SELECT COUNT(c) FROM BookChapter c WHERE c.book.id = :bookId) AS Integer)"
            + " WHERE b.id = :bookId")
    int refreshChaptersCount(@Param("bookId") UUID bookId);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.needsBookFileGeneration = :needsGeneration, b.fileGenerationFailed = CASE WHEN :needsGeneration = true THEN false ELSE b.fileGenerationFailed END, b.generationRetryCount = CASE WHEN :needsGeneration = true THEN 0 ELSE b.generationRetryCount END WHERE b.id = :bookId AND (b.needsBookFileGeneration IS NULL OR b.needsBookFileGeneration <> :needsGeneration)")
    int updateNeedsBookFileGeneration(@Param("bookId") UUID bookId, @Param("needsGeneration") boolean needsGeneration);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Book b SET b.activeWorkerTaskId = null WHERE b.id = :bookId AND b.activeWorkerTaskId IS NOT NULL")
    int clearActiveWorkerTaskId(@Param("bookId") UUID bookId);
    
    @Query("SELECT b.id FROM Book b WHERE b.library.id = :library")
    List<UUID> findIdsByLibrary(@Param("library") UUID library, Limit limit);

    @Query("SELECT b.id AS id, b.ownerId AS ownerId, b.activeWorkerTaskId AS activeWorkerTaskId, b.generationRetryCount AS generationRetryCount"
            + " FROM Book b WHERE b.id IN :books AND b.activeWorkerTaskId IS NOT NULL")
    List<BookActiveTaskProjection> findActiveWorkerTasks(@Param("books") List<UUID> books);

    /** Sources of the books and of their chapters. */
    @Query("SELECT s.id FROM Book b JOIN b.sources s WHERE b.id IN :books"
            + " UNION SELECT s.id FROM BookChapter c JOIN c.sources s WHERE c.book.id IN :books")
    List<UUID> findSourceIdsOfBooks(@Param("books") List<UUID> books);

    /** The books; Hibernate removes their rows in their own join and collection tables (tags, artists, sources, ...) first. */
    @Modifying
    @Query("DELETE FROM Book b WHERE b.id IN :books")
    int deleteByIds(@Param("books") List<UUID> books);

    /** Books linked to any of these tags (to unlink them before the tags go). */
    @Query("SELECT DISTINCT b FROM Book b JOIN b.tags t WHERE t.id IN :tags")
    List<Book> findLinkedToTags(@Param("tags") List<UUID> tags);

    /** Books linked to any of these artists (to unlink them before the artists go). */
    @Query("SELECT DISTINCT b FROM Book b JOIN b.artists a WHERE a.id IN :artists")
    List<Book> findLinkedToArtists(@Param("artists") List<UUID> artists);

    interface BookDescriptionTagTaskProjection {
        UUID getId();
        UUID getOwnerId();
        UUID getActiveDescriptionTagTaskId();
        Integer getDescriptionTagRetryCount();
    }

    interface BookDescriptionStateProjection {
        String getDescriptionHtml();
        String getShortDescriptionHtml();
        String getDescriptionHash();
        UUID getActiveDescriptionTagTaskId();
    }

    interface BookDescriptionProjection {
        UUID getId();
        String getDescriptionHtml();
        String getShortDescriptionHtml();
    }

    interface DescriptionTagCandidateCount {
        String getName();
        Long getBooks();
    }

    @Query("SELECT b.id FROM Book b WHERE b.needsDescriptionTagExtraction = true AND b.activeDescriptionTagTaskId IS NULL"
            + " AND (b.descriptionTagExtractionFailed = false OR b.descriptionTagExtractionFailed IS NULL)")
    List<UUID> findBookIdsNeedingDescriptionTags(Pageable pageable);

    @Query("SELECT b.id AS id, b.ownerId AS ownerId, b.activeDescriptionTagTaskId AS activeDescriptionTagTaskId,"
            + " b.descriptionTagRetryCount AS descriptionTagRetryCount FROM Book b WHERE b.activeDescriptionTagTaskId IS NOT NULL")
    List<BookDescriptionTagTaskProjection> findBooksWithActiveDescriptionTagTask(Pageable pageable);

    @Query("SELECT b.id AS id, b.ownerId AS ownerId, b.activeDescriptionTagTaskId AS activeDescriptionTagTaskId,"
            + " b.descriptionTagRetryCount AS descriptionTagRetryCount FROM Book b WHERE b.id IN :books AND b.activeDescriptionTagTaskId IS NOT NULL")
    List<BookDescriptionTagTaskProjection> findActiveDescriptionTagTasks(@Param("books") List<UUID> books);

    @Query("SELECT b.descriptionHtml AS descriptionHtml, b.shortDescriptionHtml AS shortDescriptionHtml,"
            + " b.descriptionHash AS descriptionHash, b.activeDescriptionTagTaskId AS activeDescriptionTagTaskId FROM Book b WHERE b.id = :bookId")
    Optional<BookDescriptionStateProjection> findDescriptionState(@Param("bookId") UUID bookId);

    @Query("SELECT b.ownerId FROM Book b WHERE b.id = :bookId")
    Optional<UUID> findOwnerId(@Param("bookId") UUID bookId);

    /** No clearAutomatically: this column is updatable = false, so cached entities cannot overwrite it. */
    @Modifying
    @Query("UPDATE Book b SET b.descriptionHash = :hash WHERE b.id = :bookId")
    int updateDescriptionHash(@Param("bookId") UUID bookId, @Param("hash") String hash);

    /** Marks for a fresh extraction run if no task is active; returns 0 otherwise. */
    @Modifying
    @Query("UPDATE Book b SET b.needsDescriptionTagExtraction = true, b.descriptionTagExtractionFailed = false,"
            + " b.descriptionTagRetryCount = 0 WHERE b.id = :bookId AND b.activeDescriptionTagTaskId IS NULL")
    int markNeedsDescriptionTagsIfIdle(@Param("bookId") UUID bookId);

    @Modifying
    @Query("UPDATE Book b SET b.needsDescriptionTagExtraction = true WHERE b.id = :bookId")
    int markNeedsDescriptionTagsKeepingRetries(@Param("bookId") UUID bookId);

    /** Returns 0 if another instance claimed it or a task is already active. */
    @Modifying
    @Query("UPDATE Book b SET b.needsDescriptionTagExtraction = false WHERE b.id = :bookId"
            + " AND b.needsDescriptionTagExtraction = true AND b.activeDescriptionTagTaskId IS NULL")
    int claimBookForDescriptionTags(@Param("bookId") UUID bookId);

    @Modifying
    @Query("UPDATE Book b SET b.activeDescriptionTagTaskId = :taskId WHERE b.id = :bookId")
    int assignDescriptionTagTask(@Param("bookId") UUID bookId, @Param("taskId") UUID taskId);

    /** Returns 0 if a different task is now active. */
    @Modifying
    @Query("UPDATE Book b SET b.activeDescriptionTagTaskId = null, b.descriptionTagRetryCount = 0, b.descriptionTagsExtractedAt = :now"
            + " WHERE b.id = :bookId AND b.activeDescriptionTagTaskId = :taskId")
    int finishDescriptionTagTask(@Param("bookId") UUID bookId, @Param("taskId") UUID taskId, @Param("now") ZonedDateTime now);

    @Modifying
    @Query("UPDATE Book b SET b.activeDescriptionTagTaskId = null WHERE b.id = :bookId AND b.activeDescriptionTagTaskId = :taskId")
    int clearDescriptionTagTask(@Param("bookId") UUID bookId, @Param("taskId") UUID taskId);

    @Modifying
    @Query("UPDATE Book b SET b.descriptionTagRetryCount = COALESCE(b.descriptionTagRetryCount, 0) + 1 WHERE b.id = :bookId")
    int incrementDescriptionTagRetryCount(@Param("bookId") UUID bookId);

    @Modifying
    @Query("UPDATE Book b SET b.descriptionTagExtractionFailed = true, b.activeDescriptionTagTaskId = null,"
            + " b.needsDescriptionTagExtraction = false WHERE b.id = :bookId")
    int markDescriptionTagExtractionFailed(@Param("bookId") UUID bookId);

    @Query("SELECT b.id AS id, b.descriptionHtml AS descriptionHtml, b.shortDescriptionHtml AS shortDescriptionHtml"
            + " FROM Book b WHERE b.descriptionHash IS NULL")
    List<BookDescriptionProjection> findWithoutDescriptionHash(Limit limit);

    @Modifying
    @Query("UPDATE Book b SET b.descriptionHash = :hash, b.needsDescriptionTagExtraction = :needs,"
            + " b.descriptionTagRetryCount = 0, b.descriptionTagExtractionFailed = false"
            + " WHERE b.id = :bookId AND b.descriptionHash IS NULL")
    int backfillDescriptionHash(@Param("bookId") UUID bookId, @Param("hash") String hash, @Param("needs") boolean needs);

    @Query("SELECT DISTINCT b FROM Book b JOIN b.descriptionTags t WHERE t.id IN :tags")
    List<Book> findLinkedToDescriptionTags(@Param("tags") List<UUID> tags);

    @Query("SELECT DISTINCT b FROM Book b JOIN b.impliedTags t WHERE t.id IN :tags")
    List<Book> findLinkedToImpliedTags(@Param("tags") List<UUID> tags);

    @Query("SELECT b.id FROM Book b WHERE EXISTS (SELECT 1 FROM b.tags t WHERE t.id IN :tags)"
            + " OR EXISTS (SELECT 1 FROM b.descriptionTags t WHERE t.id IN :tags)"
            + " OR EXISTS (SELECT 1 FROM b.impliedTags t WHERE t.id IN :tags)")
    List<UUID> findIdsWithAnyTag(@Param("tags") Collection<UUID> tags);

    /** Used for global tags not scoped to a library. */
    @Query("SELECT DISTINCT b FROM Book b JOIN b.descriptionTagCandidates c WHERE c IN :names AND b.ownerId = :ownerId")
    List<Book> findByAnyDescriptionTagCandidate(@Param("names") Collection<String> names, @Param("ownerId") UUID ownerId, Limit limit);

    @Query("SELECT DISTINCT b FROM Book b JOIN b.descriptionTagCandidates c WHERE c IN :names AND b.ownerId = :ownerId AND b.library.id = :library")
    List<Book> findByAnyDescriptionTagCandidateInLibrary(@Param("names") Collection<String> names, @Param("ownerId") UUID ownerId,
                                                         @Param("library") UUID library, Limit limit);

    @Query(value = "SELECT c AS name, COUNT(b) AS books FROM Book b JOIN b.descriptionTagCandidates c"
            + " WHERE b.ownerId = :ownerId GROUP BY c ORDER BY COUNT(b) DESC, c",
            countQuery = "SELECT COUNT(DISTINCT c) FROM Book b JOIN b.descriptionTagCandidates c WHERE b.ownerId = :ownerId")
    Page<DescriptionTagCandidateCount> findDescriptionTagCandidateCounts(@Param("ownerId") UUID ownerId, Pageable pageable);

    interface LibraryOwnerProjection {
        UUID getLibraryId();
        UUID getOwnerId();
    }

    /** Libraries with tag dedupe enabled that have undecided candidates, or NO_MATCH decisions older than {@code recheckBefore}. */
    @Query("SELECT DISTINCT b.library.id AS libraryId, b.ownerId AS ownerId FROM Book b JOIN b.descriptionTagCandidates c"
            + " WHERE b.library.tagDedupeEnabled = true AND NOT EXISTS (SELECT d.id FROM TagDedupeDecision d WHERE d.libraryId = b.library.id AND d.candidateName = c"
            + " AND (d.status <> ws.furrify.storage.domain.tag.dedupe.TagDedupeStatus.NO_MATCH OR COALESCE(d.modifiedAt, d.createdAt) > :recheckBefore))")
    List<LibraryOwnerProjection> findLibrariesWithUndecidedCandidates(@Param("recheckBefore") ZonedDateTime recheckBefore, Limit limit);

    /** Undecided candidates in the library (same cutoff as above), most common first. */
    @Query("SELECT c AS name, COUNT(b) AS books FROM Book b JOIN b.descriptionTagCandidates c WHERE b.library.id = :library"
            + " AND NOT EXISTS (SELECT d.id FROM TagDedupeDecision d WHERE d.libraryId = :library AND d.candidateName = c"
            + " AND (d.status <> ws.furrify.storage.domain.tag.dedupe.TagDedupeStatus.NO_MATCH OR COALESCE(d.modifiedAt, d.createdAt) > :recheckBefore))"
            + " GROUP BY c ORDER BY COUNT(b) DESC, c")
    List<DescriptionTagCandidateCount> findUndecidedCandidates(@Param("library") UUID library,
                                                               @Param("recheckBefore") ZonedDateTime recheckBefore, Limit limit);

    @Query("SELECT c AS name, COUNT(b) AS books FROM Book b JOIN b.descriptionTagCandidates c WHERE b.library.id = :library"
            + " GROUP BY c ORDER BY COUNT(b) DESC, c")
    List<DescriptionTagCandidateCount> findCommonCandidates(@Param("library") UUID library, Limit limit);
}
