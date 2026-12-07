package io.dataease.enterprise.domain;

import jakarta.persistence.*;

/** Persistent replay reservation and one-time browser ticket. Only credential hashes are stored. */
@Entity
@Table(name="core_external_login_credential",indexes=@Index(name="idx_external_login_expiry",columnList="expires_at"))
public class ExternalLoginCredentialEntity {
    @Id @Column(length=66) private String id;
    @Column(name="user_id") private Long userId;
    @Column(name="org_id") private Long orgId;
    @Column(length=128) private String account;
    @Column(name="redirect_path",length=2048) private String redirectPath;
    @Column(name="expires_at",nullable=false) private long expiresAt;
}
