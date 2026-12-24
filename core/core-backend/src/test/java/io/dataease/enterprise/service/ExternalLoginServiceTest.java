package io.dataease.enterprise.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.filter.RequestIdFilter;
import io.dataease.enterprise.web.ExternalLoginServer;
import io.dataease.enterprise.web.ExternalLoginUrlErrorAdvice;
import io.dataease.exception.GlobalExceptionHandler;
import org.slf4j.LoggerFactory;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import io.dataease.enterprise.domain.UserEntity;
import io.dataease.enterprise.domain.UserSecurityEntity;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockHttpServletRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ExternalLoginServiceTest extends MessageSourceTestSupport {
    private static final String SECRET="test-only-secret-012345678901234567890123456789";
    private static final String APP="external-system", ACCOUNT="13800138001", NONCE="1234567890abcdef";
    private UserRepository users;
    private UserSecurityRepository security;
    private EnterpriseAccessService access;
    private SecuritySettingService settings;
    private EnterpriseJwtService jwt;
    private DataPolicyRevision revision;
    private ExternalLoginCredentials credentials;
    private UserEntity user;
    private UserSecurityEntity state;
    private ExternalLoginService service;
    private MockHttpServletRequest request;

    @BeforeEach void setup(){
        users=mock(UserRepository.class);security=mock(UserSecurityRepository.class);
        access=mock(EnterpriseAccessService.class);settings=mock(SecuritySettingService.class);
        jwt=mock(EnterpriseJwtService.class);revision=mock(DataPolicyRevision.class);
        credentials=mock(ExternalLoginCredentials.class);
        service=new ExternalLoginService(users,security,access,settings,jwt,revision,credentials,true,APP,SECRET,
                "https://bi.example.com/bi/",300,60);
        user=new UserEntity();user.setId(7L);user.setAccount(ACCOUNT);user.setPhone("13900000000");user.setDefaultOrgId(10L);
        state=new UserSecurityEntity();state.setUserId(7L);
        when(users.findByAccountForUpdate(ACCOUNT)).thenReturn(Optional.of(user));
        when(security.findById(7L)).thenReturn(Optional.of(state));
        when(access.hasOrganization(7L,10L)).thenReturn(true);
        request=new MockHttpServletRequest();
        when(jwt.issue(eq(7L),eq(10L),eq(true),any(),any()))
                .thenReturn(new EnterpriseJwtService.IssuedToken("jwt-token","session",System.currentTimeMillis()+3600000));
    }

    @Test void capabilityFollowsConfiguredReadiness() {
        assertTrue(service.isAvailable());
        assertFalse(new ExternalLoginService(users, security, access, settings, jwt, revision, credentials,
                false, APP, SECRET, "", 300, 60).isAvailable());
        assertFalse(new ExternalLoginService(users, security, access, settings, jwt, revision, credentials,
                true, APP, "short", "", 300, 60).isAvailable());
        assertFalse(new ExternalLoginService(users, security, access, settings, jwt, revision, credentials,
                true, "invalid app", SECRET, "", 300, 60).isAvailable());
    }

    private static String sign(String action,String account,String timestamp,String nonce,String redirect) throws Exception {
        var mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(String.join("\n","v1",APP,action,account,timestamp,nonce,redirect)
                .getBytes(StandardCharsets.UTF_8)));
    }
    private ExternalLoginService.SignedRequest signed(String action,String redirect) throws Exception {
        String ts=Long.toString(System.currentTimeMillis());
        return new ExternalLoginService.SignedRequest(ACCOUNT,ts,NONCE,sign(action,ACCOUNT,ts,NONCE,redirect),redirect);
    }

    private static String simpleSign(String account,String timestamp) throws Exception {
        var mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((account+"\n"+timestamp).getBytes(StandardCharsets.UTF_8)));
    }

    private static ExternalLoginService.SignedRequest simple(String timestamp) throws Exception {
        return new ExternalLoginService.SignedRequest(ACCOUNT,timestamp,null,simpleSign(ACCOUNT,timestamp),null);
    }

    @Test void simpleUrlUsesFixedReportListAndReservesFullTimestampWindow() throws Exception {
        String ts=Long.toString(System.currentTimeMillis()+30_000);
        var body=simple(ts);
        when(credentials.create(eq(7L),eq(10L),eq(ACCOUNT),eq("/index?miniProgram=1"),anyLong()))
                .thenReturn("one-time-ticket");
        var url=service.url(null,body,request);
        assertEquals("https://bi.example.com/bi/#/authorization?ticket=one-time-ticket",url.url());
        assertEquals(60,url.expiresIn());
        var ordered=inOrder(credentials,users);
        ordered.verify(credentials).reserveSignature(body.sign(),Long.parseLong(ts)+60_001);
        ordered.verify(users).findByAccountForUpdate(ACCOUNT);
        verifyNoInteractions(jwt);
    }

    @Test void simpleUrlRejectsTamperingExpiryFutureMixedFieldsAndTokenAction() throws Exception {
        String ts=Long.toString(System.currentTimeMillis());
        var body=simple(ts);
        assertThrows(DEException.class,()->service.url(null,new ExternalLoginService.SignedRequest(
                "13800138002",ts,null,body.sign(),null),request));
        assertThrows(DEException.class,()->service.url(null,new ExternalLoginService.SignedRequest(
                ACCOUNT,ts,null,"0".repeat(64),null),request));
        assertThrows(DEException.class,()->service.url(null,simple(Long.toString(System.currentTimeMillis()-61_000)),request));
        assertThrows(DEException.class,()->service.url(null,simple(Long.toString(System.currentTimeMillis()+61_000)),request));
        assertThrows(DEException.class,()->service.url(APP,body,request));
        assertThrows(DEException.class,()->service.url(null,new ExternalLoginService.SignedRequest(
                ACCOUNT,ts,NONCE,body.sign(),null),request));
        assertThrows(DEException.class,()->service.url(null,new ExternalLoginService.SignedRequest(
                ACCOUNT,ts,null,body.sign(),"/panel/mobile?dvId=123"),request));
        assertThrows(DEException.class,()->service.token(null,body,request));
        assertThrows(DEException.class,()->service.url(null,signed("url",""),request));
        verifyNoInteractions(users,credentials,jwt);
    }

    @Test void simpleUrlReplayAndIneligibleAccountCannotIssueTicket() throws Exception {
        var body=simple(Long.toString(System.currentTimeMillis()));
        doThrow(ExternalLoginCredentials.denied()).when(credentials).reserveSignature(eq(body.sign()),anyLong());
        assertThrows(DEException.class,()->service.url(null,body,request));
        verifyNoInteractions(users,jwt);
        reset(credentials);
        when(access.isSystemAdmin(7L)).thenReturn(true);
        assertThrows(DEException.class,()->service.url(null,body,request));
        verify(credentials).reserveSignature(eq(body.sign()),anyLong());
        verify(credentials,never()).create(any(),any(),any(),any(),anyLong());
        verifyNoInteractions(jwt);
    }

    @Test void tokenUsesLoginAccountNotPhoneField() throws Exception {
        var result=service.token(APP,signed("token",""),request);
        assertEquals("jwt-token",result.token());
        assertTrue(result.expiresIn()>0);
        verify(users).findByAccountForUpdate(ACCOUNT);
        verify(jwt).issue(eq(7L),eq(10L),eq(true),any(),any());
        var audit=(EnterpriseIdentityContext.Identity)request.getAttribute("dataease.audit.identity");
        assertEquals(7L,audit.userId());assertEquals(10L,audit.organizationId());assertFalse(audit.systemAdmin());
    }

    @Test void invalidSignatureWrongAppAndActionNeverLookUpUser() throws Exception {
        var body=signed("token","");
        assertThrows(DEException.class,()->service.token("wrong",body,request));
        assertThrows(DEException.class,()->service.url(APP,body,request));
        var forged=new ExternalLoginService.SignedRequest("13800138002",body.timestamp(),body.nonce(),body.sign(),"");
        assertThrows(DEException.class,()->service.token(APP,forged,request));
        verifyNoInteractions(users,credentials,jwt);
    }

    @Test void expiredSignatureRejected() throws Exception {
        String old=Long.toString(System.currentTimeMillis()-301000);
        var body=new ExternalLoginService.SignedRequest(ACCOUNT,old,NONCE,sign("token",ACCOUNT,old,NONCE,""),"");
        assertThrows(DEException.class,()->service.token(APP,body,request));
        verifyNoInteractions(users,credentials,jwt);
    }

    @Test void replayReservationFailureDoesNotAuthenticate() throws Exception {
        doThrow(ExternalLoginCredentials.denied()).when(credentials).reserve(eq(APP),eq(NONCE),anyLong());
        assertThrows(DEException.class,()->service.token(APP,signed("token",""),request));
        verifyNoInteractions(users,jwt);
    }

    @Test void noBypassOfAccountStateAdminMembershipPasswordOrMfa() throws Exception {
        var body=signed("token","");
        user.setEnabled(false);assertThrows(DEException.class,()->service.token(APP,body,request));user.setEnabled(true);
        user.setLocked(true);assertThrows(DEException.class,()->service.token(APP,body,request));user.setLocked(false);
        when(access.isSystemAdmin(7L)).thenReturn(true);
        assertThrows(DEException.class,()->service.token(APP,body,request));
        when(access.isSystemAdmin(7L)).thenReturn(false);
        when(access.hasOrganization(7L,10L)).thenReturn(false);
        assertThrows(DEException.class,()->service.token(APP,body,request));
        when(access.hasOrganization(7L,10L)).thenReturn(true);
        state.setMustChangePassword(true);assertThrows(DEException.class,()->service.token(APP,body,request));state.setMustChangePassword(false);
        state.setMfaEnabled(true);assertThrows(DEException.class,()->service.token(APP,body,request));state.setMfaEnabled(false);
        when(settings.boolValue("security.mfa.required",false)).thenReturn(true);
        assertThrows(DEException.class,()->service.token(APP,body,request));
        verifyNoInteractions(jwt);
    }

    @Test void missingUserAndDisabledSsoAreRejected() throws Exception {
        when(users.findByAccountForUpdate(ACCOUNT)).thenReturn(Optional.empty());
        assertThrows(DEException.class,()->service.token(APP,signed("token",""),request));
        var disabled=new ExternalLoginService(users,security,access,settings,jwt,revision,credentials,false,APP,SECRET,
                "https://bi.example.com",300,60);
        assertThrows(DEException.class,()->disabled.token(APP,signed("token",""),request));
        verifyNoInteractions(jwt);
    }

    @Test void urlContainsOnlyTicketAndExchangeRevalidatesIdentity() throws Exception {
        String redirect="/preview?dvId=123";
        when(credentials.create(eq(7L),eq(10L),eq(ACCOUNT),eq(redirect),anyLong())).thenReturn("one-time-ticket");
        var url=service.url(APP,signed("url",redirect),request);
        assertEquals("https://bi.example.com/bi/#/authorization?ticket=one-time-ticket",url.url());
        assertEquals(60,url.expiresIn());
        verifyNoInteractions(jwt);
        when(credentials.consume(eq("one-time-ticket"),anyLong())).thenReturn(
                new ExternalLoginCredentials.Ticket(7L,10L,ACCOUNT,redirect,System.currentTimeMillis()+10000));
        var result=service.exchange("one-time-ticket",request);
        assertEquals("jwt-token",result.token());assertEquals(redirect,result.redirectUrl());
        user.setDefaultOrgId(11L);
        when(access.hasOrganization(7L,11L)).thenReturn(true);
        assertThrows(DEException.class,()->service.exchange("one-time-ticket",request));
        verify(jwt,times(1)).issue(anyLong(),anyLong(),anyBoolean(),any(),any());
    }

    @Test void signedMiniProgramDestinationRestrictsSessionEvenOnDesktopAgent() {
        when(credentials.consume(eq("mini-ticket"), anyLong())).thenReturn(
                new ExternalLoginCredentials.Ticket(7L, 10L, ACCOUNT, "/index?miniProgram=1", System.currentTimeMillis()+10000));
        when(jwt.issueMobile(eq(7L), eq(10L), eq(true), any(), any(), eq(Long.MAX_VALUE)))
                .thenReturn(new EnterpriseJwtService.IssuedToken("mini-token", "session", System.currentTimeMillis()+3600000));
        assertEquals("mini-token", service.exchange("mini-ticket", request).token());
        verify(jwt, never()).issue(anyLong(), anyLong(), anyBoolean(), any(), any());
    }

    @Test void externalAndAmbiguousRedirectsAreRejected() {
        for(String url:new String[]{"https://evil.invalid","//evil.invalid","/%2fexample","/\\evil","/a/../login","/login","/authorization","/preview#x"})
            assertThrows(DEException.class,()->ExternalLoginService.safeRedirect(url),url);
        assertEquals("/workbranch/index",ExternalLoginService.safeRedirect(""));
        assertEquals("/preview?dvId=123",ExternalLoginService.safeRedirect("/preview?dvId=123"));
    }

    @Test
    void urlFailureIsCorrelatedWithoutDisclosingTheCauseOrCredentialsToTheCaller() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(ExternalLoginAttempt.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            var mvc = MockMvcBuilders.standaloneSetup(new ExternalLoginServer(service))
                    .addFilters(new RequestIdFilter())
                    .setControllerAdvice(new GlobalExceptionHandler(), new ExternalLoginUrlErrorAdvice())
                    .build();
            String id = "471a6307b1b1490fbebda9da8529a13f";
            String sign = "d".repeat(64);
            String body = """
                    {"mobile":"%s","timestamp":"%s","sign":"%s"}
                    """.formatted(ACCOUNT, System.currentTimeMillis(), sign);
            mvc.perform(post("/tpa/wechat-mini-app/url").header("X-DE-Request-ID", id)
                            .contentType("application/json").content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("X-DE-Request-ID", id))
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.data").isEmpty())
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("SIGNATURE_MISMATCH"))));
            assertEquals(1, events.list.size());
            var event = events.list.getFirst();
            assertEquals(ch.qos.logback.classic.Level.WARN, event.getLevel());
            String log = event.getFormattedMessage();
            assertTrue(log.contains("SSO_DENIED flow=URL_SIMPLE reason=SIGNATURE_MISMATCH requestId=" + id));
            assertFalse(log.contains(ACCOUNT) || log.contains(sign) || log.contains(SECRET));
            assertNull(event.getThrowableProxy());
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @Test
    void distinguishesClockProtocolReplayAndAccountFailuresWithoutLoggingInputs() throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(ExternalLoginAttempt.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            var now = simple(Long.toString(System.currentTimeMillis()));
            service.url(null, now, request);
            assertTrue(events.list.isEmpty());
            assertThrows(DEException.class, () -> service.url(null, simple(Long.toString(System.currentTimeMillis() - 90_000)), request));
            assertThrows(DEException.class, () -> service.url(null, simple(Long.toString(System.currentTimeMillis() + 90_000)), request));
            assertThrows(DEException.class, () -> service.url(APP, now, request));
            assertThrows(DEException.class, () -> service.url("untrusted-header", now, request));
            assertThrows(DEException.class, () -> service.url(null, simple("1234567890"), request));
            assertThrows(DEException.class, () -> service.url(APP, signed("url", "https://example.org/private"), request));
            doThrow(ExternalLoginCredentials.denied()).when(credentials).reserveSignature(anyString(), anyLong());
            assertThrows(DEException.class, () -> service.url(null, now, request));
            user.setLocked(true);
            assertThrows(DEException.class, () -> service.token(APP, signed("token", ""), request));
            var logs = events.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertEquals(8, logs.size());
            assertTrue(logs.get(0).matches(".*reason=TIMESTAMP_EXPIRED .*ageMs=[0-9]+ toleranceMs=60000"));
            assertTrue(logs.get(1).matches(".*reason=TIMESTAMP_IN_FUTURE .*ageMs=-[0-9]+ toleranceMs=60000"));
            assertTrue(logs.get(2).contains("flow=URL_FULL reason=NONCE_FORMAT_INVALID"));
            assertTrue(logs.get(2).contains("appIdPresent=true noncePresent=false redirectPresent=false"));
            assertTrue(logs.get(3).contains("reason=APP_ID_MISMATCH"));
            assertTrue(logs.get(4).contains("reason=TIMESTAMP_FORMAT_INVALID"));
            assertTrue(logs.get(5).contains("reason=REDIRECT_INVALID"));
            assertTrue(logs.get(6).contains("reason=SIGNATURE_REPLAY"));
            assertTrue(logs.get(7).contains("flow=TOKEN_FULL reason=ACCOUNT_LOCKED"));
            for (String value : java.util.List.of(ACCOUNT, SECRET, APP, now.sign(), NONCE, "untrusted-header", "example.org")) {
                assertFalse(logs.stream().anyMatch(line -> line.contains(value)));
            }
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }
}
