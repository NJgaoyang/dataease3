package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.UserEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import java.util.*;

public interface UserRepository extends JpaRepository<UserEntity, Long> {
    Optional<UserEntity> findByAccountIgnoreCase(String account);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where lower(u.account)=lower(:account)")
    Optional<UserEntity> findByAccountForUpdate(String account);
    List<UserEntity> findByDefaultOrgId(Long orgId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where u.id=:id")
    Optional<UserEntity> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") Long id);
    @Query("""
            select u from UserEntity u where u.enabled=true and u.locked=false
            and exists(select m.id from OrgMemberEntity m where m.userId=u.id and m.organizationId=:oid)
            and (locate(lower(:keyword),lower(u.name))>0 or locate(lower(:keyword),lower(u.account))>0)
            order by u.id
            """)
    List<UserEntity> ownershipCandidates(@org.springframework.data.repository.query.Param("oid") Long oid,
        @org.springframework.data.repository.query.Param("keyword") String keyword,org.springframework.data.domain.Pageable page);
}
