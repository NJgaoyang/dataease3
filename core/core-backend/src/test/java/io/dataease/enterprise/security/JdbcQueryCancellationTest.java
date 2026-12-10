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
    @Test void alreadyCompletedDriverQueryIsAnIdempotentLogicalCancellation() throws Exception {
        String id="4123456789abcdef0123456789abcdef";
        var request=new MockHttpServletRequest();
        request.addHeader("X-DE-Request-ID",id);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,false,false,"idempotent",true));
        Statement statement=mock(Statement.class);
        doThrow(new java.sql.SQLException("Unknown thread id","HY000",1094)).when(statement).cancel();
        try {
            try(var registration=JdbcQueryCancellation.track(statement)){
                JdbcQueryCancellation.cancel(id);
                JdbcQueryCancellation.cancel(id);
                org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class, registration::checkCancelled);
                verify(statement,times(1)).cancel();
            }
            org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,()->JdbcQueryCancellation.track(statement));
        } finally {
            EnterpriseIdentityContext.clear();
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test void unexpectedDriverCancellationFailureIsNotSilenced() throws Exception {
        String id="5123456789abcdef0123456789abcdef";
        var request=new MockHttpServletRequest();
        request.addHeader("X-DE-Request-ID",id);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,false,false,"driver-error",true));
        Statement statement=mock(Statement.class);
        doThrow(new java.sql.SQLException("Connection lost","08006",0)).when(statement).cancel();
        try(var registration=JdbcQueryCancellation.track(statement)){
            org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,()->JdbcQueryCancellation.cancel(id));
            org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,registration::checkCancelled);
        } finally {
            EnterpriseIdentityContext.clear();
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test void abortBeforeRegistrationIsScopedAndPreventsLaterStatements() throws Exception {
        String id="1123456789abcdef0123456789abcdef";
        var request=new MockHttpServletRequest();
        request.addHeader("X-DE-Request-ID",id);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var owner=new EnterpriseIdentityContext.Identity(1L,10L,false,false,"early-owner",true);
        var other=new EnterpriseIdentityContext.Identity(1L,10L,false,false,"other-session",true);
        Statement statement=mock(Statement.class);
        try {
            EnterpriseIdentityContext.set(owner);
            JdbcQueryCancellation.cancel(id);
            EnterpriseIdentityContext.set(other);
            try(var registration=JdbcQueryCancellation.track(statement)){
                registration.checkCancelled();
            }
            EnterpriseIdentityContext.set(owner);
            var failure=org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,
                    () -> JdbcQueryCancellation.track(statement));
            org.junit.jupiter.api.Assertions.assertEquals("57014", failure.getSQLState());
            verify(statement,never()).cancel();
        } finally {
            EnterpriseIdentityContext.clear();
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test void cancelledRegistrationRejectsResultsAndSubsequentStatements() throws Exception {
        String id="2123456789abcdef0123456789abcdef";
        var request=new MockHttpServletRequest();
        request.addHeader("X-DE-Request-ID",id);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L,10L,false,false,"during-owner",true));
        Statement statement=mock(Statement.class);
        try {
            try(var registration=JdbcQueryCancellation.track(statement)){
                JdbcQueryCancellation.cancel(id);
                org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class, registration::checkCancelled);
            }
            org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,
                    () -> JdbcQueryCancellation.track(statement));
            verify(statement,times(1)).cancel();
        } finally {
            EnterpriseIdentityContext.clear();
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
