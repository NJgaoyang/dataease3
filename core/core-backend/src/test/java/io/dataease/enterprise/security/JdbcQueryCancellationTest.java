package io.dataease.enterprise.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.sql.Statement;
import static org.mockito.Mockito.*;

class JdbcQueryCancellationTest {
    @Test void onlyOwningSessionCanCancelAndClosedStatementsAreNeverReused() throws Exception {
        String id="0123456789abcdef0123456789abcdef";
        var request=new MockHttpServletRequest();
        request.addHeader("X-DE-Request-ID",id);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var owner=new EnterpriseIdentityContext.Identity(1L,10L,false,false,"owner",true);
        EnterpriseIdentityContext.set(owner);
        Statement statement=mock(Statement.class);
        try{
            try(var tracked=JdbcQueryCancellation.track(statement)){
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(2L,10L,false,false,"other",true));
                JdbcQueryCancellation.cancel(id);
                EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,11L,false,false,"owner",true));
                JdbcQueryCancellation.cancel(id);
                verify(statement,never()).cancel();
                EnterpriseIdentityContext.set(owner);
                JdbcQueryCancellation.cancel(id);
                verify(statement,times(1)).cancel();
            }
            JdbcQueryCancellation.cancel(id);
            verify(statement,times(1)).cancel();
        }finally{
            EnterpriseIdentityContext.clear();
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
