package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_template_preview", indexes = @Index(name = "idx_template_preview_expiry", columnList = "expires_at"))
@Getter @Setter
public class TemplatePreviewEntity {
    @Id @Column(name = "scene_id") private Long sceneId;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(name = "org_id", nullable = false) private Long organizationId;
    @Column(name = "session_family", nullable = false, length = 64) private String sessionFamily;
    @Column(name = "chart_ids", nullable = false, columnDefinition = "LONGTEXT") private String chartIds;
    @Column(name = "expires_at", nullable = false) private long expiresAt;
    @Column(name = "consumed", nullable = false) private boolean consumed;
}
