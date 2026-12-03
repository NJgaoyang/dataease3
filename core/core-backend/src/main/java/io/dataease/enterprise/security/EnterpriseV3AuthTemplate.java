package io.dataease.enterprise.security;

import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.template.V3AuthTemplate;
import org.springframework.stereotype.Component;

@Component
public class EnterpriseV3AuthTemplate implements V3AuthTemplate {
    private final UserRepository users;
    public EnterpriseV3AuthTemplate(UserRepository users){this.users=users;}
    @Override
    public V3BaseUser getUserInfo(Long uid){
        UserEntity user=users.findById(uid).orElse(null);
        return user==null?null:new V3BaseUser(user.getId(),user.getDefaultOrgId(),user.getAccount(),user.getName(),user.isEnabled());
    }
}
