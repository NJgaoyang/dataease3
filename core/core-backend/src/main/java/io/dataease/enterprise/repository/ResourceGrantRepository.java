package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.ResourceGrantEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface ResourceGrantRepository extends JpaRepository<ResourceGrantEntity, Long> {
    List<ResourceGrantEntity> findByResourceTypeAndResourceId(String type, Long resourceId);
    List<ResourceGrantEntity> findByResourceTypeAndOrganizationId(String type, Long organizationId);
    List<ResourceGrantEntity> findBySubjectTypeAndSubjectIdAndResourceType(String subjectType, Long subjectId, String type);
    List<ResourceGrantEntity> findBySubjectTypeAndSubjectId(String subjectType, Long subjectId);
    Optional<ResourceGrantEntity> findByResourceTypeAndResourceIdAndSubjectTypeAndSubjectIdAndOrganizationId(
            String type, Long resourceId, String subjectType, Long subjectId, Long organizationId);
    void deleteByResourceTypeAndResourceIdAndSubjectTypeAndSubjectIdAndOrganizationId(
            String type, Long resourceId, String subjectType, Long subjectId, Long organizationId);
    void deleteBySubjectTypeAndSubjectId(String subjectType, Long subjectId);
    void deleteByOrganizationId(Long organizationId);
    void deleteBySubjectTypeAndSubjectIdAndOrganizationId(String subjectType, Long subjectId, Long organizationId);
}
