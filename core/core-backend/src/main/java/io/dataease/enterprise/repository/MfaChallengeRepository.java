package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.MfaChallengeEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;

public interface MfaChallengeRepository extends JpaRepository<MfaChallengeEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from MfaChallengeEntity c where c.id=:id")
    Optional<MfaChallengeEntity> findForUpdate(String id);
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("delete from MfaChallengeEntity e where e.expiresAt < :timestamp")
    int deleteByExpiresAtLessThan(@org.springframework.data.repository.query.Param("timestamp") long timestamp);
    void deleteByUserId(Long userId);
}
