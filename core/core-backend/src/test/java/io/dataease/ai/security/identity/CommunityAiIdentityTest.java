package io.dataease.ai.security.identity;

import io.dataease.ai.support.AiErrors;
import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.domain.UserSessionEntity;
import io.dataease.enterprise.repository.UserSessionRepository;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.security.EnterpriseJwtService;
import io.dataease.api.permissions.auth.api.InteractiveAuthApi;
import io.dataease.license.manage.F2CLicManage;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.i18n.Translator;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.context.support.StaticMessageSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class CommunityAiIdentityTest {
    private final EnterpriseAccessService enterprise = mock(EnterpriseAccessService.class);
    private final UserSessionRepository sessions = mock(UserSessionRepository.class);
    private final UserSecurityRepository security = mock(UserSecurityRepository.class);
    private final StaticApplicationContext beans = new StaticApplicationContext();
    private final StaticListableBeanFactory legacy = new StaticListableBeanFactory();
    private final AiDeploymentMode.State state = new AiDeploymentMode.State(AiDeploymentMode.Mode.COMMUNITY_RBAC, "community-rbac-v1");
    private AiAccess access;
    private UserEntity user;

    @BeforeEach void setup() {
        new Translator().setMessageSource(new StaticMessageSource());
        beans.getBeanFactory().registerSingleton("communityAiIdentity", new CommunityAiIdentity(enterprise, sessions, security));
        beans.refresh();
        var license = mock(F2CLicManage.class);
        legacy.addBean("license", license);
        access = new AiAccess(legacy.getBeanProvider(InteractiveAuthApi.class),
                new AiDeploymentMode(beans));
        user = new UserEntity(); user.setId(7L); user.setAccount("u"); user.setName("User");
        var session = new UserSessionEntity(); session.setId("sid"); session.setSessionFamily("family");
        when(sessions.findById("sid")).thenReturn(Optional.of(session));
        when(sessions.countActiveFamily(eq(7L), eq(10L), eq("family"), anyLong())).thenReturn(1L);
        when(security.findById(7L)).thenReturn(Optional.empty());
        live(false, false);
        assertEquals(state, access.mode());
        verifyNoInteractions(license);
    }

    private void live(boolean admin, boolean orgAdmin) {
        when(enterprise.authenticate(any(EnterpriseJwtService.Claims.class))).thenAnswer(invocation -> {
            var claim = invocation.<EnterpriseJwtService.Claims>getArgument(0);
            return new EnterpriseAccessService.AuthenticatedActor(new EnterpriseIdentityContext.Identity(
                    claim.userId(), claim.organizationId(), admin, orgAdmin, claim.sessionId(), true), user);
        });
    }

    private void foreground(boolean admin, boolean orgAdmin) {
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L, 10L, admin, orgAdmin, "sid", true));
        V3UserUtil.setUid(7L);
        V3UserUtil.setUser(new V3BaseUser(7L, 10L, "u", "User", true));
        V3UserUtil.setSystemAdmin(admin);
    }

    @AfterEach void clear() {
        EnterpriseIdentityContext.clear(); V3UserUtil.clear(); beans.close();
    }

    @Test void missingRbacAndHistoricalLicenseStateNeverAuthorizeExecution() {
        assertThrows(AiErrors.Failure.class, () -> new AiDeploymentMode(null).current());
        var deployment = new AiDeploymentMode(beans);
        assertThrows(AiErrors.Failure.class, () -> deployment.inScope(
                new AiDeploymentMode.State(AiDeploymentMode.Mode.LICENSED, "old"), () -> "denied"));
    }

    @Test void authenticatedCommunityModeBindsOrganizationAndSessionFamily() {
        foreground(false, false);
        var owner = access.capture();
        assertEquals(10L, owner.organization());
        assertEquals("family", owner.sessionFamily());
        assertFalse(AiAccess.binding(owner).contains(":family"));
        access.verify(owner, false);
        assertThrows(AiErrors.Failure.class, () -> access.verify(owner, true));
        assertThrows(AiErrors.Failure.class, () -> access.audit(owner, 10L));
        assertThrows(AiErrors.Failure.class, () -> access.verify(new AiAccess.Identity(7L, 11L, null, state, "family"), false));
    }

    @Test void foregroundCannotBorrowAnotherLiveSessionFamily() {
        foreground(false, false);
        var owner = access.capture();
        when(sessions.countActiveFamily(eq(7L), eq(10L), eq("other-family"), anyLong())).thenReturn(1L);
        var other = new AiAccess.Identity(7L, 10L, null, state, "other-family");
        assertThrows(AiErrors.Failure.class, () -> access.verify(other, false));
        access.verify(owner, false);
        assertThrows(AiErrors.Failure.class, () -> new AiIdentityScope(access).call(null, () -> "denied"));
    }

    @Test void workerUsesRbacIdentityAndClearsItEvenOnFailure() {
        foreground(false, false);
        var owner = access.capture();
        EnterpriseIdentityContext.clear(); V3UserUtil.clear();
        var scope = new AiIdentityScope(access);
        assertEquals("ok", scope.call(owner, () -> {
            assertEquals(7L, V3UserUtil.getUid());
            assertEquals(10L, V3UserUtil.getUser().getOid());
            assertEquals(owner, access.capture());
            assertNull(EnterpriseIdentityContext.requireVerifiedActor().sessionId());
            assertFalse(V3UserUtil.isSysAdmin());
            return "ok";
        }));
        assertNull(EnterpriseIdentityContext.get());
        assertNull(V3UserUtil.getUid());
        assertThrows(IllegalStateException.class, () -> scope.call(owner, () -> { throw new IllegalStateException(); }));
        assertNull(EnterpriseIdentityContext.get());
        assertNull(V3UserUtil.getUid());
        when(sessions.countActiveFamily(eq(7L), eq(10L), eq("family"), anyLong())).thenReturn(0L);
        assertThrows(AiErrors.Failure.class, () -> scope.call(owner, () -> "denied"));
    }

    @Test void acceptedUseNeverBypassesRevocationAndAuditIsAdminScoped() {
        foreground(false, true); live(false, true);
        var owner = access.capture();
        var accepted = access.acceptUsage(owner);
        access.audit(owner, 10L);
        assertThrows(AiErrors.Failure.class, () -> access.audit(owner, 11L));
        when(sessions.countActiveFamily(eq(7L), eq(10L), eq("family"), anyLong())).thenReturn(0L);
        assertThrows(AiErrors.Failure.class, () -> access.withAcceptedUsage(accepted, () -> "denied"));
    }

    @Test void foregroundScopeRestoresVerifiedSessionAndCannotChangeOwner() {
        foreground(true, false); live(true, false);
        var original = EnterpriseIdentityContext.get();
        var owner = access.capture();
        access.verify(owner, true);
        assertEquals("ok", new AiIdentityScope(access).call(owner, () -> {
            assertEquals("sid", EnterpriseIdentityContext.requireVerifiedActor().sessionId());
            assertTrue(V3UserUtil.isSysAdmin());
            return "ok";
        }));
        assertEquals(original, EnterpriseIdentityContext.get());
        assertTrue(V3UserUtil.isSysAdmin());
        live(false, false);
        assertThrows(AiErrors.Failure.class, () -> new AiIdentityScope(access).call(owner, () -> "denied"));
    }
}
