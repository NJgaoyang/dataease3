package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.OrgMemberEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface OrgMemberRepository extends JpaRepository<OrgMemberEntity, Long> {
    boolean existsByUserIdAndOrganizationId(Long userId, Long organizationId);
    Optional<OrgMemberEntity> findByUserIdAndOrganizationId(Long userId, Long organizationId);
    List<OrgMemberEntity> findByUserId(Long userId);
    List<OrgMemberEntity> findByOrganizationId(Long organizationId);
    void deleteByUserIdAndOrganizationId(Long userId, Long organizationId);
    void deleteByUserId(Long userId);
    void deleteByOrganizationId(Long organizationId);
}
