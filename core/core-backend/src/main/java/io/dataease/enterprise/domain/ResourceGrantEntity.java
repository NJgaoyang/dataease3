package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_auth", indexes = {
        @Index(name = "idx_core_auth_resource", columnList = "resource_type,resource_id"),
        @Index(name = "idx_core_auth_subject", columnList = "subject_type,subject_id,org_id"),
        @Index(name = "uk_core_auth", columnList = "resource_type,resource_id,subject_type,subject_id,org_id", unique = true)
})
@Getter @Setter
public class ResourceGrantEntity {
    @Id private Long id;
    @Column(name = "resource_type", nullable = false, length = 32) private String resourceType;
    @Column(name = "resource_id", nullable = false) private Long resourceId;
    @Column(name = "subject_type", nullable = false, length = 16) private String subjectType;
    @Column(name = "subject_id", nullable = false) private Long subjectId;
    @Column(name = "org_id") private Long organizationId;
    @Column(name = "permission_weight", nullable = false) private int permissionWeight;
    @Column(name = "permission_ext", nullable = false) private int permissionExt;
    @Column(name = "created_by", nullable = false) private Long createdBy;
    @Column(name = "updated_at", nullable = false) private long updatedAt;
}
