package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.MetricAlertChannel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;

public interface MetricAlertChannelRepository extends JpaRepository<MetricAlertChannel, Long> {
    List<MetricAlertChannel> findByOwnerIdAndOrgIdOrderByIdDesc(Long ownerId, Long orgId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from MetricAlertChannel a where a.id = ?1")
    Optional<MetricAlertChannel> lockById(Long id);
}
