package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_audit_log", indexes = {
        @Index(name = "idx_core_audit_user", columnList = "user_id"),
        @Index(name = "idx_core_audit_time", columnList = "created_at")
})
@Getter @Setter
public class AuditLogEntity {
    @Id private Long id;
    @Column(name = "user_id") private Long userId;
    @Column(name = "org_id") private Long organizationId;
    @Column(nullable = false, length = 16) private String action;
    @Column(nullable = false, length = 512) private String path;
    @Column(name = "remote_ip", length = 64) private String remoteIp;
    @Column(name = "status_code", nullable = false) private int statusCode;
    @Column(name = "elapsed_ms", nullable = false) private long elapsedMs;
    @Column(name = "created_at", nullable = false) private long createdAt;
}
