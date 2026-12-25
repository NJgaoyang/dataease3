package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.MetricAlertRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

public interface MetricAlertRuleRepository extends JpaRepository<MetricAlertRule, Long> {
    List<MetricAlertRule> findByOwnerIdAndOrgIdOrderByIdDesc(Long ownerId, Long orgId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from MetricAlertRule a where a.id = ?1")
    Optional<MetricAlertRule> lockById(Long id);

    boolean existsByChannelId(Long channelId);

    List<MetricAlertRule> findTop20ByEnabledTrueAndNextAtLessThanEqualAndLeaseUntilLessThanOrderByNextAtAsc(
            Long now, Long expired);
}
