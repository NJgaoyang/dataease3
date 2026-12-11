package io.dataease.ai.dao.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name="core_ai_report_history", indexes={
        @Index(name="idx_ai_report_history_owner", columnList="owner_id,org_id,created_at"),
        @Index(name="idx_ai_report_history_expiry", columnList="expires_at")
})
public class CoreAiReportHistory {
    @Id @Column(name="id",length=36,nullable=false)
    private String id;
    @Column(name="owner_id",nullable=false)
    private Long ownerId;
    @Column(name="org_id",nullable=false)
    private Long orgId;
    @Column(name="created_at",nullable=false)
    private Long createdAt;
    @Column(name="expires_at",nullable=false)
    private Long expiresAt;
    @Lob @Column(name="payload",nullable=false)
    private String payload;
}
