package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_resource", indexes = {
        @Index(name = "uk_core_resource", columnList = "resource_type,resource_id", unique = true),
        @Index(name = "idx_core_resource_parent", columnList = "resource_type,parent_resource_id")
})
@Getter @Setter
public class ResourceEntity {
    @Id private Long id;
    @Column(name = "resource_type", nullable = false, length = 32) private String resourceType;
    @Column(name = "resource_id", nullable = false) private Long resourceId;
    @Column(name = "parent_resource_id") private Long parentResourceId;
    @Column(name = "owner_id") private Long ownerId;
    // Menus are global; business resources always have an owning organization on creation.
    @Column(name = "org_id") private Long organizationId;
    @Column(nullable = false, length = 255) private String name;
    @Column(nullable = false) private boolean leaf = true;
    @Column(name = "extra_flag", nullable = false) private int extraFlag;
    @Column(name = "extra_flag1", nullable = false) private int extraFlag1;
    @Column(name = "created_at", nullable = false) private long createdAt;
    @Column(name = "updated_at", nullable = false) private long updatedAt;
}
