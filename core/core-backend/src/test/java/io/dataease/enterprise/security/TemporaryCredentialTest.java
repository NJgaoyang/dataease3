package io.dataease.enterprise.security;

import io.dataease.enterprise.domain.UserSecurityEntity;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TemporaryCredentialTest {
    @Test void temporaryPasswordIsUniqueAndSingleUse(){
        assertNotEquals(TemporaryCredential.generate(),TemporaryCredential.generate());
        var state=new UserSecurityEntity();
        state.setUserId(2L);
        TemporaryCredential.issue(state,1000);
        assertTrue(TemporaryCredential.mayLogin(state,1001));
        TemporaryCredential.consume(state,"session-a",1001);
        assertFalse(TemporaryCredential.mayLogin(state,1002));
        assertFalse(TemporaryCredential.mayRotate(state,"session-b",1002));
        assertTrue(TemporaryCredential.mayRotate(state,"session-a",1002));
        assertFalse(TemporaryCredential.mayRotate(state,"session-a",1001+15*60_000L));
        TemporaryCredential.issue(state,2000);
        assertFalse(TemporaryCredential.mayRotate(state,"session-a",2001));
        assertTrue(TemporaryCredential.mayLogin(state,2001));
        assertFalse(TemporaryCredential.mayLogin(state,2000+24*60*60_000L));
    }
    @Test void rotationDeadlineNeverExtendsCredentialValidity(){
        var state=new UserSecurityEntity();
        state.setUserId(2L);
        TemporaryCredential.issue(state,1000);
        long expiry=state.getTemporaryExpiresAt();
        assertEquals(1001+15*60_000L,TemporaryCredential.rotationDeadline(state,1001));
        assertEquals(expiry,TemporaryCredential.rotationDeadline(state,expiry-1));
        TemporaryCredential.consume(state,"session",expiry-1);
        assertEquals(expiry,state.getTemporaryExpiresAt());
        assertThrows(IllegalStateException.class,()->TemporaryCredential.rotationDeadline(state,expiry-1));
    }
    @Test void legacySharedPasswordCannotBeUsedExceptBootstrapAdmin(){
        var state=new UserSecurityEntity();
        state.setUserId(2L);
        state.setMustChangePassword(true);
        assertFalse(TemporaryCredential.mayLogin(state,1000));
        state.setUserId(1L);
        assertTrue(TemporaryCredential.mayLogin(state,1000));
    }
}
