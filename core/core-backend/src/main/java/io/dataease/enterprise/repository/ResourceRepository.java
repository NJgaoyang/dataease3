package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.ResourceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface ResourceRepository extends JpaRepository<ResourceEntity, Long> {
    Optional<ResourceEntity> findByResourceTypeAndResourceId(String type, Long resourceId);
    List<ResourceEntity> findByResourceTypeAndResourceIdIn(String type, Collection<Long> resourceIds);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select r from ResourceEntity r where r.resourceType=:type and r.resourceId=:rid")
    Optional<ResourceEntity> findForUpdate(@org.springframework.data.repository.query.Param("type") String type,
                                           @org.springframework.data.repository.query.Param("rid") Long resourceId);
    List<ResourceEntity> findByResourceTypeOrderByNameAsc(String type);
    List<ResourceEntity> findByResourceTypeAndOrganizationId(String type, Long organizationId);
    List<ResourceEntity> findByResourceTypeAndOrganizationIdOrderByNameAsc(String type, Long organizationId);
    List<ResourceEntity> findByResourceTypeAndParentResourceId(String type, Long parentResourceId);
    List<ResourceEntity> findByOwnerId(Long ownerId);
    boolean existsByOrganizationId(Long organizationId);
}
