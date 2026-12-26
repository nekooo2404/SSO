package vn.company.sso.management.coordination;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface SchedulerLeaseRepository extends JpaRepository<SchedulerLeaseEntity, String> {

    @Modifying
    @Query("""
            UPDATE SchedulerLeaseEntity l
               SET l.ownerId = :ownerId,
                   l.acquiredAt = :now,
                   l.expiresAt = :expiresAt,
                   l.updatedAt = :now
             WHERE l.leaseKey = :leaseKey
               AND (l.expiresAt <= :now OR l.ownerId = :ownerId)
            """)
    int tryTakeoverOrRenew(
            @Param("leaseKey") String leaseKey,
            @Param("ownerId") String ownerId,
            @Param("now") Instant now,
            @Param("expiresAt") Instant expiresAt
    );

    @Modifying
    @Query("DELETE FROM SchedulerLeaseEntity l WHERE l.leaseKey = :leaseKey AND l.ownerId = :ownerId")
    int releaseByOwner(@Param("leaseKey") String leaseKey, @Param("ownerId") String ownerId);
}
