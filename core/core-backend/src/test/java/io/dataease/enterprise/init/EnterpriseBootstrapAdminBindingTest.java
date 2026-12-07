package io.dataease.enterprise.init;

import io.dataease.enterprise.domain.OrganizationEntity;
import io.dataease.enterprise.domain.RoleEntity;
import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.OrganizationRepository;
import io.dataease.enterprise.repository.UserRepository;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.EnterpriseConstants;
import io.dataease.enterprise.security.PasswordPolicy;
import io.dataease.enterprise.service.MembershipService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.mockito.Mockito.*;

class EnterpriseBootstrapAdminBindingTest {
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final UserSecurityRepository security = mock(UserSecurityRepository.class);
    private final MembershipService memberships = mock(MembershipService.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final PasswordPolicy passwordPolicy = mock(PasswordPolicy.class);
    private final EnterpriseBootstrap bootstrap = new EnterpriseBootstrap(
            organizations, users, security, memberships, passwords, passwordPolicy, "", ".");

    @BeforeEach
    void setup() {
        var root = new OrganizationEntity();
        root.setId(EnterpriseConstants.ROOT_ORGANIZATION_ID);
        when(organizations.findById(root.getId())).thenReturn(Optional.of(root));
        var role = new RoleEntity();
        role.setId(99L);
        when(memberships.ensureSystemAdminRole()).thenReturn(role);
        when(users.count()).thenReturn(2L);
    }

    @Test
    void restoresReservedAdminBindingWithoutChangingCredentials() throws Exception {
        var admin = new UserEntity();
        admin.setId(EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID);
        admin.setAccount("admin");
        when(users.findById(admin.getId())).thenReturn(Optional.of(admin));
        bootstrap.run(null);
        verify(memberships).ensureBootstrapMembership(admin.getId(), EnterpriseConstants.ROOT_ORGANIZATION_ID, 99L);
        verify(users, never()).save(any());
        verifyNoInteractions(passwords, passwordPolicy, security);
    }

    @Test
    void neverElevatesAnUnrelatedAccount() throws Exception {
        var user = new UserEntity();
        user.setId(EnterpriseConstants.BOOTSTRAP_ADMIN_USER_ID);
        user.setAccount("ordinary-user");
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        bootstrap.run(null);
        verify(memberships, never()).ensureBootstrapMembership(anyLong(), anyLong(), anyLong());
        verify(users, never()).save(any());
    }
}
