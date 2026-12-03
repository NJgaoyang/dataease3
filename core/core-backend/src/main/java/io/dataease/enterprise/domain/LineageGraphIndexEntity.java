package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Derived canonical graph; visibility is evaluated at read time, not persisted as permissions. */
@Entity
@Table(name="core_lineage_graph_index",indexes=@Index(name="idx_lineage_graph_updated",columnList="updated_at"))
@Getter @Setter
public class LineageGraphIndexEntity {
    @Id @Column(name="dataset_id") private Long datasetId;
    @Column(name="metadata_digest",nullable=false,length=64) private String metadataDigest;
    @Column(name="graph_json",nullable=false,columnDefinition="LONGTEXT") private String graphJson;
    @Column(name="updated_at",nullable=false) private long updatedAt;
}
