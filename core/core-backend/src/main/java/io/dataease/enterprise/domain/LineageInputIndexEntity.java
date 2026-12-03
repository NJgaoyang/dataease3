package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Derived metadata only; never stores query rows, credentials or raw SQL. */
@Entity
@Table(name="core_lineage_input_index",indexes=@Index(name="idx_lineage_input_dataset",columnList="dataset_id"))
@Getter @Setter
public class LineageInputIndexEntity {
    @Id @Column(name="input_id") private Long inputId;
    @Column(name="dataset_id",nullable=false) private Long datasetId;
    @Column(name="metadata_digest",nullable=false,length=64) private String metadataDigest;
    @Column(name="references_json",nullable=false,columnDefinition="LONGTEXT") private String referencesJson;
    @Column(name="updated_at",nullable=false) private long updatedAt;
}
