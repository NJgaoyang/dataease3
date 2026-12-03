package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.MfaChallengeEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.Optional;

public interface MfaChallengeRepository extends JpaRepository<MfaChallengeEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from MfaChallengeEntity c where c.id=:id")
    Optional<MfaChallengeEntity> findForUpdate(String id);
    long deleteByExpiresAtLessThan(long timestamp);
    void deleteByUserId(Long userId);
}
