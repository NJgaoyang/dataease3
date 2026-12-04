package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_user_session", indexes = {
        @Index(name = "idx_core_session_user", columnList = "user_id"),
        @Index(name = "idx_core_session_exp", columnList = "expires_at")
})
@Getter @Setter
public class UserSessionEntity {
    @Id @Column(length = 64) private String id;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(name = "org_id", nullable = false) private Long organizationId;
    @Column(name = "created_at", nullable = false) private long createdAt;
    @Column(name = "expires_at", nullable = false) private long expiresAt;
    @Column(name = "revoked_at") private Long revokedAt;
    @Column(name = "session_family", length = 64) private String sessionFamily;
    @Column(name = "remote_ip", length = 64) private String remoteIp;
    @Column(name = "user_agent", length = 512) private String userAgent;
}
