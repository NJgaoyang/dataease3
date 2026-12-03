package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Rebuildable schema-derived metadata; no raw SQL, query data or access decisions. */
@Entity
@Table(name="core_lineage_projection_index",indexes=@Index(name="idx_lineage_projection_dataset",columnList="dataset_id"))
@Getter @Setter
public class LineageProjectionIndexEntity {
    @Id @Column(name="input_id") private Long inputId;
    @Column(name="dataset_id",nullable=false) private Long datasetId;
    @Column(name="datasource_id",nullable=false) private Long datasourceId;
    @Column(name="sql_digest",nullable=false,length=64) private String sqlDigest;
    @Column(name="snapshot_json",nullable=false,columnDefinition="LONGTEXT") private String snapshotJson;
    @Column(name="updated_at",nullable=false) private long updatedAt;
}
