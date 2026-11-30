package dev.finedata.sources.internal;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

interface SourceRepository extends JpaRepository<SourceRow, UUID> {
    @Query("""
            select s from SourceRow s where
            (locate(lower(:term),lower(s.name)) > 0 or locate(lower(:term),lower(s.host)) > 0
             or locate(lower(:term),lower(s.databaseName)) > 0)
            and (:status is null or s.status = :status)
            """)
    Page<SourceRow> search(@Param("term") String term, @Param("status") SourceContracts.Status status, Pageable page);

    @Modifying
    @Query("""
            update SourceRow s set s.status = :status, s.lastTestAt = :at, s.lastTestMessage = :message,
                s.version = s.version + 1 where s.id = :id and s.version = :version
            """)
    int applyTest(UUID id, Long version, SourceContracts.Status status, Instant at, String message);
}
