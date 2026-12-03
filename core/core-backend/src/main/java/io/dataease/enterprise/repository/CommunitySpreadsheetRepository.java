package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.CommunitySpreadsheetEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface CommunitySpreadsheetRepository extends JpaRepository<CommunitySpreadsheetEntity,Long> {
    Optional<CommunitySpreadsheetEntity> findByIdAndOrganizationId(Long id,Long organizationId);
    List<CommunitySpreadsheetEntity> findByOrganizationIdOrderByNameAscIdAsc(Long organizationId);
    List<CommunitySpreadsheetEntity> findByOrganizationIdAndParentId(Long organizationId,Long parentId);
    Optional<CommunitySpreadsheetEntity> findByOrganizationIdAndParentIdAndName(Long organizationId,Long parentId,String name);
}
