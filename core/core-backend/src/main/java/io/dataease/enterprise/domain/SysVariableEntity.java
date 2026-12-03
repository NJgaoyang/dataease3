package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name="core_sys_variable",indexes=@Index(name="uk_core_sys_var_name",columnList="name",unique=true))
@Getter @Setter
public class SysVariableEntity {
    @Id private Long id;
    @Column(nullable=false,length=32) private String type;
    @Column(nullable=false,length=128) private String name;
    @Column(name="min_value") private Long min;
    @Column(name="max_value") private Long max;
    @Column(name="start_time",length=32) private String startTime;
    @Column(name="end_time",length=32) private String endTime;
    @Column(name="created_at",nullable=false) private long createdAt;
    @Column(name="updated_at",nullable=false) private long updatedAt;
    @Column(name="scope_config",columnDefinition="TEXT") private String scopeConfig;
}
