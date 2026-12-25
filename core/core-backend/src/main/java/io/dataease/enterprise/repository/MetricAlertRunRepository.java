package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.MetricAlertRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

public interface MetricAlertRunRepository extends JpaRepository<MetricAlertRun, Long> {
    List<MetricAlertRun> findTop100ByOwnerIdAndOrgIdOrderByExecutedAtDesc(Long ownerId, Long orgId);
    @Transactional
    long deleteTop500ByExecutedAtLessThan(Long before);
}
