package io.dataease.ai.dao.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Explicitly saved personal association definitions. No query rows, SQL, model text or credentials. */
@Entity
@Table(name = "core_ai_join_plan", indexes = {
        @Index(name = "idx_ai_join_owner", columnList = "owner_id,org_id,created_at")
})
public class CoreAiJoinPlan {
    @Id @Column(name = "id", length = 36, nullable = false)
    private String id;
    @Column(name = "owner_id", nullable = false)
    private Long ownerId;
    @Column(name = "org_id", nullable = false)
    private Long orgId;
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
    @Column(name = "plan_name", length = 80, nullable = false)
    private String name;
    @Column(name = "payload", length = 8192, nullable = false)
    private String payload;
}
