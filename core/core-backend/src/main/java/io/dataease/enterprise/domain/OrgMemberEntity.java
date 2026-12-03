package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_org_member", indexes = {
        @Index(name = "idx_core_org_member_user", columnList = "user_id"),
        @Index(name = "idx_core_org_member_org", columnList = "org_id"),
        @Index(name = "uk_core_org_member", columnList = "user_id,org_id", unique = true)
})
@Getter @Setter
public class OrgMemberEntity {
    @Id private Long id;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(name = "org_id", nullable = false) private Long organizationId;
    @Column(name = "joined_at", nullable = false) private long joinedAt;
}
