package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.RoleEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface RoleRepository extends JpaRepository<RoleEntity, Long> {
    List<RoleEntity> findByOrganizationIdOrderByBuiltInDescNameAsc(Long organizationId);
    List<RoleEntity> findByOrganizationIdIsNullOrderByBuiltInDescNameAsc();
    Optional<RoleEntity> findByNameAndOrganizationId(String name, Long organizationId);
    List<RoleEntity> findByIdIn(Collection<Long> ids);
}
