package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.UserSessionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface UserSessionRepository extends JpaRepository<UserSessionEntity, String> {
    List<UserSessionEntity> findByUserIdOrderByCreatedAtDesc(Long userId);
    org.springframework.data.domain.Page<UserSessionEntity> findByUserId(Long userId,org.springframework.data.domain.Pageable page);
    long countByUserId(Long userId);
    @Query("select count(s) from UserSessionEntity s where s.userId=:uid and s.organizationId=:oid and (s.sessionFamily=:family or (s.sessionFamily is null and s.id=:family)) and s.revokedAt is null and s.expiresAt>:now")
    long countActiveFamily(@Param("uid") Long userId,@Param("oid") Long organizationId,@Param("family") String family,@Param("now") long timestamp);
    @Query("select s from UserSessionEntity s where s.userId=:uid or s.organizationId in :orgs")
    org.springframework.data.domain.Page<UserSessionEntity> visible(@Param("uid") Long userId,@Param("orgs") java.util.Collection<Long> orgs,org.springframework.data.domain.Pageable page);
    @Query("select count(s) from UserSessionEntity s where s.userId=:uid or s.organizationId in :orgs")
    long countVisible(@Param("uid") Long userId,@Param("orgs") java.util.Collection<Long> orgs);
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("delete from UserSessionEntity e where e.expiresAt < :timestamp")
    int deleteByExpiresAtLessThan(@org.springframework.data.repository.query.Param("timestamp") long timestamp);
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
