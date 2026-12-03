package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_user", indexes = {
        @Index(name = "idx_core_user_org", columnList = "default_org_id"),
        @Index(name = "uk_core_user_account", columnList = "account", unique = true)
})
@Getter @Setter
@org.hibernate.annotations.DynamicUpdate
public class UserEntity {
    @Id private Long id;
    @Column(nullable = false, length = 128) private String account;
    @Column(nullable = false, length = 128) private String name;
    @Column(name = "password_hash", nullable = false, length = 100) private String passwordHash;
    @Column(length = 256) private String email;
    @Column(name = "phone_prefix", length = 16) private String phonePrefix;
    @Column(length = 32) private String phone;
    @Column(nullable = false) private boolean enabled = true;
    @Column(nullable = false) private boolean locked;
    @Column(name = "locked_until") private Long lockedUntil;
    @Column(name = "failed_attempts", nullable = false) private int failedAttempts;
    @Column(nullable = false) private int origin;
    @Column(name = "default_org_id", nullable = false) private Long defaultOrgId;
    @Column(nullable = false, length = 16) private String language = "zh-CN";
    @Column(name = "created_at", nullable = false) private long createdAt;
    @Column(name = "updated_at", nullable = false) private long updatedAt;
}
