package io.dataease.enterprise.security;

import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.repository.*;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FreshActorTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test void removedMemberCannotRegisterOrTransferResourceUsingOldIdentity(){
        var users=mock(UserRepository.class);
        var orgs=mock(OrganizationRepository.class);
        var memberships=mock(MembershipRepository.class);
        var members=mock(OrgMemberRepository.class);
        var access=new EnterpriseAccessService(users,orgs,mock(RoleRepository.class),memberships,members);
        var sessions=mock(UserSessionRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(access,"sessions",sessions);
        var session=new io.dataease.enterprise.domain.UserSessionEntity();
        session.setId("s");session.setUserId(1L);session.setOrganizationId(2L);
        session.setExpiresAt(System.currentTimeMillis()+60_000);
        when(sessions.findById("s")).thenReturn(Optional.of(session));
        var user=new UserEntity();user.setId(1L);
        when(users.findById(1L)).thenReturn(Optional.of(user));
        when(orgs.existsById(2L)).thenReturn(true);
        when(members.existsByUserIdAndOrganizationId(1L,2L)).thenReturn(true,false);
        var old=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"s",true);
        assertDoesNotThrow(()->access.requireFreshActor(old));
        assertThrows(DEException.class,()->access.requireFreshActor(old));
    }

    @Test void revokedSessionCannotContinuePolicyMutation(){
        var access=new EnterpriseAccessService(mock(UserRepository.class),mock(OrganizationRepository.class),
                mock(RoleRepository.class),mock(MembershipRepository.class),mock(OrgMemberRepository.class));
        var sessions=mock(UserSessionRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(access,"sessions",sessions);
        var session=new io.dataease.enterprise.domain.UserSessionEntity();
        session.setId("s");session.setUserId(1L);session.setOrganizationId(2L);
        session.setExpiresAt(System.currentTimeMillis()+60_000);session.setRevokedAt(System.currentTimeMillis());
        when(sessions.findById("s")).thenReturn(Optional.of(session));
        assertThrows(DEException.class,()->access.requireFreshActor(
                new EnterpriseIdentityContext.Identity(1L,2L,false,false,"s",true)));
    }
}
