package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.RowPolicyEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface RowPolicyRepository extends JpaRepository<RowPolicyEntity, Long> {
    List<RowPolicyEntity> findByDatasetIdOrderByUpdatedAtDesc(Long datasetId);
    List<RowPolicyEntity> findByDatasetIdAndSubjectType(Long datasetId, String subjectType);
    void deleteByDatasetId(Long datasetId);
    void deleteBySubjectTypeAndSubjectId(String subjectType, Long subjectId);
}
