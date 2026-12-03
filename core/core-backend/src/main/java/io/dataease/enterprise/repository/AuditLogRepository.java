package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.AuditLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long> {
    long deleteByCreatedAtLessThan(long timestamp);
}
