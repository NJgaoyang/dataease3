package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.OrganizationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface OrganizationRepository extends JpaRepository<OrganizationEntity, Long> {
    List<OrganizationEntity> findByParentIdOrderBySortOrderAscNameAsc(Long parentId);
    Optional<OrganizationEntity> findByNameAndParentId(String name, Long parentId);
}
