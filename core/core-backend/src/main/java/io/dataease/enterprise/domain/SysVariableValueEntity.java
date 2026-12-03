package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name="core_sys_variable_value",indexes=@Index(name="idx_core_sys_var_value",columnList="variable_id"))
@Getter @Setter
public class SysVariableValueEntity {
    @Id private Long id;
    @Column(name="variable_id",nullable=false) private Long variableId;
    @Column(length=1024) private String value;
    @Column(name="value_desc",length=1024) private String valueDesc;
    @Column(name="begin_value",length=1024) private String begin;
    @Column(name="end_value",length=1024) private String end;
}
