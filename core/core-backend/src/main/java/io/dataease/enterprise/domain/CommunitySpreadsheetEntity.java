package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name="community_spreadsheet",indexes={
        @Index(name="idx_community_sheet_org_parent",columnList="org_id,parent_id"),
        @Index(name="uk_community_sheet_name",columnList="org_id,parent_id,name",unique=true)})
@Getter @Setter
public class CommunitySpreadsheetEntity {
    @Id private Long id;
    @Column(name="org_id",nullable=false) private Long organizationId;
    @Column(name="parent_id",nullable=false) private Long parentId;
    @Column(nullable=false,length=128) private String name;
    @Column(nullable=false) private boolean folder;
    @Column(nullable=false) private int status;
    @Column(name="revision",nullable=false) private int revision;
    @Column(name="created_by",nullable=false) private Long createdBy;
    @Column(name="updated_by",nullable=false) private Long updatedBy;
    @Column(name="created_at",nullable=false) private long createdAt;
    @Column(name="updated_at",nullable=false) private long updatedAt;
}
