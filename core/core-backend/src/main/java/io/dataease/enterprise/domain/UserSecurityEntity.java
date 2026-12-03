package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_user_security")
@Getter @Setter
public class UserSecurityEntity {
    @Id @Column(name = "user_id") private Long userId;
    @Column(name = "must_change_password", nullable = false) private boolean mustChangePassword;
    @Column(name = "password_changed_at") private Long passwordChangedAt;
    @Column(name = "mfa_secret", length = 1024) private String mfaSecret;
    @Column(name = "mfa_enabled", nullable = false) private boolean mfaEnabled;
    @Column(name = "mfa_failed_attempts", nullable = false) private int mfaFailedAttempts;
    @Column(name = "mfa_failure_window", nullable = false) private long mfaFailureWindow;
    @Column(name = "temporary_expires_at", nullable = false) private long temporaryExpiresAt;
    @Column(name = "temporary_session", nullable = false, length = 64) private String temporarySession = "";
}
