package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.ColumnPolicyEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface ColumnPolicyRepository extends JpaRepository<ColumnPolicyEntity, Long> {
    List<ColumnPolicyEntity> findByDatasetIdOrderByUpdatedAtDesc(Long datasetId);
    List<ColumnPolicyEntity> findByDatasetIdAndSubjectType(Long datasetId, String subjectType);
    void deleteByDatasetId(Long datasetId);
    void deleteBySubjectTypeAndSubjectId(String subjectType, Long subjectId);
}
