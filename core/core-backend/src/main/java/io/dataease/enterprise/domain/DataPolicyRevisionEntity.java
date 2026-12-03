package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name="core_data_policy_revision")
@Getter @Setter
public class DataPolicyRevisionEntity {
    @Id @Column(name="id") private Long id;
    @Column(name="revision",nullable=false) private long revision;
}
