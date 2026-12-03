package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_mfa_challenge", indexes = @Index(name = "idx_core_mfa_user", columnList = "user_id"))
@Getter @Setter
public class MfaChallengeEntity {
    @Id @Column(length = 64) private String id;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(name = "expires_at", nullable = false) private long expiresAt;
    @Column(name = "used_at") private Long usedAt;
    @Column(name = "failed_attempts", nullable = false) private int failedAttempts;
}
