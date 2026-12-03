package io.dataease.enterprise.security;

import io.dataease.api.permissions.user.api.CurrentPasswordVerifier;
import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.exception.DEException;
import io.dataease.result.ResultCode;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Re-authenticates the current user before sensitive operations.
 * This deliberately uses the same persistent credential as normal login.
 */
@Component
public class EnterpriseCurrentPasswordVerifier implements CurrentPasswordVerifier {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final ResourceAuthorizationService authorization;

    public EnterpriseCurrentPasswordVerifier(UserRepository users, PasswordEncoder passwords,
                                             ResourceAuthorizationService authorization) {
        this.users = users;
        this.passwords = passwords;
        this.authorization = authorization;
    }

    @Override
    @Transactional(readOnly = true)
    public void verify(String password) {
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.require();
        if (actor.sessionId() == null) throw denied();
        UserEntity user = users.findById(actor.userId()).orElseThrow(this::denied);
        if (!user.isEnabled() || user.isLocked() || password == null
                || !passwords.matches(password, user.getPasswordHash())) {
            throw denied();
        }
    }

    @Override
    public void verifyEnginePermission() {
        EnterpriseIdentityContext.Identity actor = EnterpriseIdentityContext.require();
        if (actor.systemAdmin()) return;
        // System parameters live under the SYSTEM menu/resource. Deny when the concrete menu
        // grant is absent rather than falling back to identity-only checks.
        boolean allowed = authorization.check(new BusiPerCheckDTO(
                io.dataease.constant.AuthResourceEnum.SYSTEM.getMenuId(),
                BusiResourceEnum.MENU, AuthEnum.MANAGE));
        if (!allowed) throw denied();
    }

    @Override
    public void verifyPluginPermission() {
        // Plugin installation/removal remains subject to the original commercial feature gate.
        // This verifier only establishes identity and administrator authority.
        if (!EnterpriseIdentityContext.require().systemAdmin()) throw denied();
    }

    private DEException denied() {
        return new DEException(ResultCode.PERMISSION_NO_ACCESS.code(), "敏感操作验证失败");
    }
}
