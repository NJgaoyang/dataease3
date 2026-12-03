package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.MembershipEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface MembershipRepository extends JpaRepository<MembershipEntity, Long> {
    List<MembershipEntity> findByUserId(Long userId);
    List<MembershipEntity> findByOrganizationId(Long organizationId);
    List<MembershipEntity> findByRoleId(Long roleId);
    boolean existsByUserIdAndOrganizationIdAndRoleId(Long userId, Long organizationId, Long roleId);
    void deleteByUserIdAndOrganizationIdAndRoleId(Long userId, Long organizationId, Long roleId);
    void deleteByUserIdAndOrganizationId(Long userId, Long organizationId);
    void deleteByOrganizationId(Long organizationId);
}
