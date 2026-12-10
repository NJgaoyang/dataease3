package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.AuditLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AuditLogRepository extends JpaRepository<AuditLogEntity, Long> {
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("delete from AuditLogEntity e where e.createdAt < :timestamp")
    int deleteByCreatedAtLessThan(@org.springframework.data.repository.query.Param("timestamp") long timestamp);
}
