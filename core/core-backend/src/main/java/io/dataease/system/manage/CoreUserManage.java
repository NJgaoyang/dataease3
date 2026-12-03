package io.dataease.system.manage;

import io.dataease.enterprise.repository.UserRepository;
import io.dataease.license.config.XpackInteract;
import org.springframework.stereotype.Component;

@Component
public class CoreUserManage {
    private final UserRepository users;
    public CoreUserManage(UserRepository users) { this.users = users; }

    @XpackInteract(value = "coreUserManage", replace = true)
    public String getUserName(Long uid) {
        if (uid == null) return "";
        return users.findById(uid).map(user -> user.getName() == null ? user.getAccount() : user.getName()).orElse("");
    }
}
