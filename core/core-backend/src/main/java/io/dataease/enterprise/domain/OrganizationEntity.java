package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_org", indexes = @Index(name = "idx_core_org_parent", columnList = "parent_id"))
@Getter @Setter
public class OrganizationEntity {
    @Id private Long id;
    @Column(nullable = false, length = 128) private String name;
    @Column(name = "parent_id") private Long parentId;
    @Column(nullable = false) private int sortOrder;
    @Column(nullable = false, length = 16) private String status = "ENABLE";
    @Column(name = "created_at", nullable = false) private long createdAt;
    @Column(name = "updated_at", nullable = false) private long updatedAt;
}
