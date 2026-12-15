package io.dataease.enterprise.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Comment;

/** Fresh databases need the same table that StandaloneSchemaLifecycle creates on upgrade. */
@Entity
@Table(name = "core_canvas_publication_revision")
@Comment("仪表板及大屏发布版本")
@Getter
@Setter
public class CanvasPublicationRevisionEntity {
    @Id
    @Column(name = "canvas_id", nullable = false)
    @Comment("画布 ID")
    private Long canvasId;

    @Column(name = "revision", nullable = false)
    @Comment("画布发布或删除时递增的版本号")
    private long revision;
}
