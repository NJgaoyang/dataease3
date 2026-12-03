package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_role", indexes = @Index(name = "idx_core_role_org", columnList = "org_id"))
@Getter @Setter
public class RoleEntity {
    @Id private Long id;
    @Column(nullable = false, length = 128) private String name;
    @Column(name = "type_code", nullable = false) private int typeCode;
    @Column(name = "org_id") private Long organizationId;
    @Column(length = 512) private String description;
    @Column(name = "built_in", nullable = false) private boolean builtIn;
    @Column(name = "created_at", nullable = false) private long createdAt;
}
