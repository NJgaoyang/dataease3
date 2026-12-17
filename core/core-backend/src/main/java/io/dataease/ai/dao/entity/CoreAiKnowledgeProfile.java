package io.dataease.ai.dao.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Comment;

/** A bounded, optimistic-versioned document per actor/organization/proxy/deployment mode. */
@Getter
@Setter
@Entity
@Table(name="core_ai_knowledge_profile")
@Comment("AI personal business knowledge and report recipes")
public class CoreAiKnowledgeProfile {
    @Id @Column(name="owner_key",length=64,nullable=false)
    @Comment("Stable scoped owner SHA-256; excludes login session")
    private String ownerKey;
    @Version @Column(name="row_version",nullable=false)
    @Comment("Optimistic lock version")
    private Long rowVersion;
    @Column(name="updated_at",nullable=false)
    private Long updatedAt;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.LONGVARCHAR)
    @Column(name="payload",nullable=false,length=org.hibernate.Length.LONG32,columnDefinition="LONGTEXT")
    @Comment("Bounded private knowledge entries; no query results")
    private String payload;
}
