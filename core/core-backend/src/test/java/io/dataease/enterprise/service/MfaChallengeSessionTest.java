package io.dataease.enterprise.service;

import io.dataease.enterprise.security.EnterpriseIdentityContext;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MfaChallengeSessionTest {
    @Test void onlyThePendingLoginThatCreatedTheChallengeMayUseIt(){
        var first=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"first",false);
        var second=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"second",false);
        var verified=new EnterpriseIdentityContext.Identity(1L,2L,false,false,"first",true);
        assertTrue(AuthenticationService.matchesPendingChallenge(first,1L,"first"));
        assertFalse(AuthenticationService.matchesPendingChallenge(second,1L,"first"));
        assertFalse(AuthenticationService.matchesPendingChallenge(first,3L,"first"));
        assertFalse(AuthenticationService.matchesPendingChallenge(verified,1L,"first"));
        assertFalse(AuthenticationService.matchesPendingChallenge(first,1L,null));
        assertFalse(AuthenticationService.matchesPendingChallenge(first,1L,""));
        assertFalse(AuthenticationService.matchesPendingChallenge(null,1L,"first"));
    }
}
