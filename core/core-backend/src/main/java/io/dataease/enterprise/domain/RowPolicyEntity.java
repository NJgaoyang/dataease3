package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "core_dataset_row_rule", indexes = {
        @Index(name = "idx_core_row_dataset", columnList = "dataset_id"),
        @Index(name = "idx_core_row_subject", columnList = "subject_type,subject_id")
})
@Getter @Setter
public class RowPolicyEntity {
    @Id private Long id;
    @Column(name = "dataset_id", nullable = false) private Long datasetId;
    @Column(nullable = false) private boolean enabled = true;
    @Column(name = "subject_type", nullable = false, length = 32) private String subjectType;
    @Column(name = "subject_id") private Long subjectId;
    @Lob @Column(name = "expression_tree", nullable = false) private String expressionTree;
    @Lob @Column(name = "whitelist_user") private String whitelistUser;
    @Lob @Column(name = "whitelist_role") private String whitelistRole;
    @Lob @Column(name = "whitelist_org") private String whitelistOrg;
    @Column(name = "export_data", nullable = false) private boolean exportData;
    @Column(name = "updated_at", nullable = false) private long updatedAt;
}
