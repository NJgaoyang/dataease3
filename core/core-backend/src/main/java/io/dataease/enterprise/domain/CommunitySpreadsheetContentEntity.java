package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name="community_spreadsheet_content")
@Getter @Setter
public class CommunitySpreadsheetContentEntity {
    @Id private Long id;
    @Column(name="draft_data",nullable=false,columnDefinition="LONGTEXT") private String draftData="{}";
    @Column(name="published_data",nullable=false,columnDefinition="LONGTEXT") private String publishedData="";
    @Column(name="draft_params",nullable=false,columnDefinition="LONGTEXT") private String draftParams="";
    @Column(name="published_params",nullable=false,columnDefinition="LONGTEXT") private String publishedParams="";
    @Column(name="draft_remark",nullable=false,length=1024) private String draftRemark="";
    @Column(name="published_remark",nullable=false,length=1024) private String publishedRemark="";
}
