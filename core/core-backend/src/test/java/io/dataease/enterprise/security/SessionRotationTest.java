package io.dataease.enterprise.security;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.enterprise.repository.UserSessionRepository;
import io.dataease.enterprise.service.SecuritySettingService;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionRotationTest extends MessageSourceTestSupport {
    @Test void consumedSessionCannotCreateAnotherSuccessor(){
        var sessions=mock(UserSessionRepository.class);
        var settings=mock(SecuritySettingService.class);
        when(settings.longValue(anyString(),anyLong())).thenReturn(300000L);
        when(sessions.consumeActive(eq("old"),eq(1L),eq(2L),anyLong())).thenReturn(1,0);
        var jwt=new EnterpriseJwtService(sessions,settings,"x".repeat(64),300000L);
        var identity=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"old",true);
        var old = new io.dataease.enterprise.domain.UserSessionEntity();
        old.setId("old");
        old.setSessionFamily("family");
        when(sessions.findById("old")).thenReturn(java.util.Optional.of(old));
        assertNotNull(jwt.rotate(identity,null,null).token());
        assertThrows(DEException.class,()->jwt.rotate(identity,null,null));
        verify(sessions,times(1)).save(argThat(s -> "family".equals(s.getSessionFamily())));
    }

    @Test void restrictedSessionHonorsAbsoluteDeadline(){
        var sessions=mock(UserSessionRepository.class);
        var settings=mock(SecuritySettingService.class);
        when(settings.longValue(anyString(),anyLong())).thenReturn(300000L);
        var jwt=new EnterpriseJwtService(sessions,settings,"x".repeat(64),300000L);
        long deadline=System.currentTimeMillis()+60000L;
        var issued=jwt.issue(1L,2L,false,null,null,deadline);
        assertEquals(deadline,issued.expiresAt());
        verify(sessions).save(argThat(s->s.getExpiresAt()==deadline));
    }

    @Test void incompleteMfaCannotConsumeSession(){
        var sessions=mock(UserSessionRepository.class);
        var jwt=new EnterpriseJwtService(sessions,mock(SecuritySettingService.class),"x".repeat(64),300000L);
        var identity=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"old",false);
        assertThrows(DEException.class,()->jwt.rotate(identity,null,null));
        verifyNoInteractions(sessions);
    }

    @Test void organizationSwitchConsumesSourceSessionExactlyOnce(){
        var sessions=mock(UserSessionRepository.class);
        var settings=mock(SecuritySettingService.class);
        when(settings.longValue(anyString(),anyLong())).thenReturn(300000L);
        when(sessions.consumeActive(eq("old"),eq(1L),eq(2L),anyLong())).thenReturn(1,0);
        var jwt=new EnterpriseJwtService(sessions,settings,"x".repeat(64),300000L);
        var identity=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"old",true);
        assertNotNull(jwt.rotateToOrganization(identity,3L,null,null).token());
        assertThrows(DEException.class,()->jwt.rotateToOrganization(identity,4L,null,null));
        verify(sessions,times(1)).save(argThat(s->Long.valueOf(3L).equals(s.getOrganizationId())));
    }

    @Test void completedMfaConsumesPendingSessionExactlyOnce(){
        var sessions=mock(UserSessionRepository.class);
        var settings=mock(SecuritySettingService.class);
        when(settings.longValue(anyString(),anyLong())).thenReturn(300000L);
        when(sessions.consumeActive(eq("pending"),eq(1L),eq(2L),anyLong())).thenReturn(1,0);
        var jwt=new EnterpriseJwtService(sessions,settings,"x".repeat(64),300000L);
        var pending=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"pending",false);
        assertNotNull(jwt.completeMfa(pending,null,null).token());
        assertThrows(DEException.class,()->jwt.completeMfa(pending,null,null));
        verify(sessions,times(1)).save(any());
    }
}
