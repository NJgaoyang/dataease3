package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.UserSessionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface UserSessionRepository extends JpaRepository<UserSessionEntity, String> {
    List<UserSessionEntity> findByUserIdOrderByCreatedAtDesc(Long userId);
    long deleteByExpiresAtLessThan(long timestamp);
    @Modifying(flushAutomatically = true)
    @Query("update UserSessionEntity s set s.revokedAt=:now where s.id=:id and s.userId=:uid and s.organizationId=:oid and s.revokedAt is null and s.expiresAt>:now")
    int consumeActive(@Param("id") String id,@Param("uid") Long userId,@Param("oid") Long organizationId,@Param("now") long timestamp);
    @Modifying(flushAutomatically = true)
    @Query("update UserSessionEntity s set s.revokedAt=:now where s.id=:id and s.revokedAt is null")
    int revokeActive(@Param("id") String id,@Param("now") long timestamp);
    @Modifying(flushAutomatically = true)
    @Query("update UserSessionEntity s set s.revokedAt=:now where s.userId=:uid and s.revokedAt is null")
    int revokeAllActive(@Param("uid") Long userId,@Param("now") long timestamp);
    @Modifying(flushAutomatically = true)
    @Query("update UserSessionEntity s set s.revokedAt=:now where s.userId=:uid and s.organizationId=:oid and s.revokedAt is null")
    int revokeOrganization(@Param("uid") Long userId,@Param("oid") Long organizationId,@Param("now") long timestamp);
}
