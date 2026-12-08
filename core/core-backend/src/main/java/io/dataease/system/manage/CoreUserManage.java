package io.dataease.system.manage;

import io.dataease.enterprise.repository.UserRepository;
import org.springframework.stereotype.Component;

@Component
public class CoreUserManage {
    private final UserRepository users;
    public CoreUserManage(UserRepository users) { this.users = users; }

    public String getUserName(Long uid) {
        if (uid == null) return "";
        return users.findById(uid).map(user -> user.getName() == null ? user.getAccount() : user.getName()).orElse("");
    }
}
