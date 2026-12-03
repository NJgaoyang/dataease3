package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name="core_user_variable_binding",indexes={
        @Index(name="idx_core_user_var_user",columnList="user_id"),
        @Index(name="uk_core_user_var",columnList="user_id,variable_id",unique=true)
})
@Getter @Setter
public class UserVariableBindingEntity {
    @Id private Long id;
    @Column(name="user_id",nullable=false) private Long userId;
    @Column(name="variable_id",nullable=false) private Long variableId;
    @Lob @Column(name="binding_json",nullable=false) private String bindingJson;
    @Column(name="resolved_value",length=2048) private String resolvedValue;
}
