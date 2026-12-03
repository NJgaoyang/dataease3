package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_dataset_column_rule", indexes = {
        @Index(name = "idx_core_col_dataset", columnList = "dataset_id"),
        @Index(name = "idx_core_col_subject", columnList = "subject_type,subject_id")
})
@Getter @Setter
public class ColumnPolicyEntity {
    @Id private Long id;
    @Column(name = "dataset_id", nullable = false) private Long datasetId;
    @Column(nullable = false) private boolean enabled = true;
    @Column(name = "subject_type", nullable = false, length = 32) private String subjectType;
    @Column(name = "subject_id") private Long subjectId;
    @Lob @Column(nullable = false) private String permissions;
    @Lob @Column(name = "whitelist_user") private String whitelistUser;
    @Column(name = "updated_at", nullable = false) private long updatedAt;
}
