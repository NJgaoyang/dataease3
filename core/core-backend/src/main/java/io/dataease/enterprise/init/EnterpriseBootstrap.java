package io.dataease.enterprise.init;

import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.enterprise.service.MembershipService;
import io.dataease.utils.IDUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;

@Component
@Order(10)
public class EnterpriseBootstrap implements ApplicationRunner {
    private final OrganizationRepository organizations;
    private final UserRepository users;
    private final UserSecurityRepository security;
    private final MembershipService memberships;
    private final PasswordEncoder passwords;
    private final PasswordPolicy passwordPolicy;
    private final String configuredAdminPassword;
    private final String home;

    public EnterpriseBootstrap(OrganizationRepository organizations, UserRepository users,
                               UserSecurityRepository security, MembershipService memberships,
                               PasswordEncoder passwords, PasswordPolicy passwordPolicy,
                               @Value("${dataease.bootstrap.admin-password:}") String configuredAdminPassword,
                               @Value("${dataease.home:.}") String home) {
        this.organizations = organizations;
        this.users = users;
        this.security = security;
        this.memberships = memberships;
        this.passwords = passwords;
        this.passwordPolicy = passwordPolicy;
        this.configuredAdminPassword = configuredAdminPassword;
        this.home = home;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        OrganizationEntity root = organizations.findById(EnterpriseConstants.ROOT_ORGANIZATION_ID).orElseGet(() -> {
            OrganizationEntity org = new OrganizationEntity();
            org.setId(EnterpriseConstants.ROOT_ORGANIZATION_ID);
            org.setName("默认组织");
            org.setSortOrder(1);
            org.setCreatedAt(System.currentTimeMillis());
            org.setUpdatedAt(org.getCreatedAt());
            return organizations.save(org);
        });
        memberships.ensureBuiltInRoles(root.getId());
        RoleEntity systemAdmin = memberships.ensureSystemAdminRole();

        if (users.count() == 0) {
            String password = bootstrapPassword();
            passwordPolicy.validateInitial(password);
            UserEntity admin = new UserEntity();
            admin.setId(EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID);
            admin.setAccount("admin");
            admin.setName("管理员");
            admin.setPasswordHash(passwords.encode(password));
            admin.setEnabled(true);
            admin.setDefaultOrgId(root.getId());
            admin.setLanguage("zh-CN");
            admin.setCreatedAt(System.currentTimeMillis());
            admin.setUpdatedAt(admin.getCreatedAt());
            users.save(admin);

            UserSecurityEntity state = new UserSecurityEntity();
            state.setUserId(admin.getId());
            state.setMustChangePassword(true);
            security.save(state);

            memberships.ensureBootstrapMembership(admin.getId(), root.getId(), systemAdmin.getId());
            memberships.ensureBootstrapMembership(admin.getId(), root.getId(), memberships.orgAdminRole(root.getId()).getId());
            memberships.ensureBootstrapMembership(admin.getId(), root.getId(), memberships.defaultRole(root.getId()).getId());
        } else {
            // Restore a missing binding only for the reserved bootstrap account, not
            // for an arbitrary user named admin. Never reset credentials or unlock it.
            users.findById(EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID)
                    .filter(admin -> "admin".equals(admin.getAccount()))
                    .ifPresent(admin -> memberships.ensureBootstrapMembership(
                            admin.getId(), root.getId(), systemAdmin.getId()));
        }
    }

    private String bootstrapPassword() throws Exception {
        if (StringUtils.isNotBlank(configuredAdminPassword)) return configuredAdminPassword;
        Path file = Paths.get(home).resolve("conf/bootstrap-admin-password").toAbsolutePath().normalize();
        if (Files.isRegularFile(file)) return Files.readString(file, StandardCharsets.UTF_8).trim();
        String generated = "DE-" + java.util.UUID.randomUUID().toString().replace("-", "") + "-A9";
        Files.createDirectories(file.getParent());
        Files.writeString(file, generated + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")); }
        catch (UnsupportedOperationException ignored) { }
        return generated;
    }
}
