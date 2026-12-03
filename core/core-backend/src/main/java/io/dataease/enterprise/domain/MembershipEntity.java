package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_user_role", indexes = {
        @Index(name = "idx_core_user_role_user", columnList = "user_id"),
        @Index(name = "idx_core_user_role_org", columnList = "org_id"),
        @Index(name = "uk_core_user_role", columnList = "user_id,org_id,role_id", unique = true)
})
@Getter @Setter
public class MembershipEntity {
    @Id private Long id;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(name = "org_id", nullable = false) private Long organizationId;
    @Column(name = "role_id", nullable = false) private Long roleId;
    @Column(name = "created_at", nullable = false) private long createdAt;
}
