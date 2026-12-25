package io.dataease.enterprise.alert;

import io.dataease.config.ConfigurationTransport;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.utils.JsonUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static io.dataease.enterprise.alert.AlertSpec.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MetricAlertTest extends io.dataease.testutil.MessageSourceTestSupport {
    static final LocalDate TODAY = LocalDate.of(2024, 3, 1);
    static AlertSpec spec(Period p, Condition c, int consecutive, boolean grouped) {
        return new AlertSpec("日报", "11", "12", "13", grouped ? "14" : "", p, c,
                new BigDecimal("20"), consecutive, "09:00", "15", true);
    }

    @AfterEach void clear() {
        V3UserUtil.clear();
        EnterpriseIdentityContext.clear();
    }

    @Test void completeCalendarPeriodsAndRollover() {
        var month = spec(Period.MONTH, Condition.RISE, 1, false);
        assertEquals("2024-02-01 至 2024-02-29", month.window(TODAY, 0).label());
        assertEquals("2023-12-01 至 2023-12-31", month.window(TODAY, 2).label());
        assertEquals("2024-02-19 至 2024-02-25", spec(Period.WEEK, Condition.FALL, 1, false).window(TODAY, 0).label());
        var now = ZonedDateTime.parse("2024-01-01T09:00:00+08:00");
        assertEquals(now.plusDays(1).toInstant().toEpochMilli(), month.next(now));
        assertEquals(now.toInstant().toEpochMilli(), month.next(now.minusSeconds(1)));
        assertEquals(month, JsonUtil.parseObject(JsonUtil.toJSONString(month).toString(), AlertSpec.class));
        assertThrows(DEException.class, () -> spec(Period.ALL, Condition.RISE, 1, false).validate());
        assertThrows(DEException.class, () -> spec(Period.MONTH, Condition.RISE, 8, false).validate());
    }

    @Test void comparesEachGroupWithItselfAndReusesDates() throws Exception {
        var dates = new ArrayList<String>();
        var sample = AlertEvaluation.evaluate(spec(Period.YESTERDAY, Condition.FALL, 2, true), TODAY, w -> {
            dates.add(w.label());
            return switch (dates.size()) {
                case 1 -> Map.of("上海", BigDecimal.valueOf(40), "南京", BigDecimal.valueOf(79));
                case 2 -> Map.of("上海", BigDecimal.valueOf(60), "南京", BigDecimal.valueOf(100));
                default -> Map.of("上海", BigDecimal.valueOf(100), "南京", BigDecimal.valueOf(125));
            };
        });
        assertTrue(sample.matched());
        assertTrue(sample.detail().contains("上海 40"));
        assertFalse(sample.detail().contains("南京"));
        assertEquals(List.of("2024-02-29","2024-02-28","2024-02-27"), dates);
    }

    @Test void missingDataAndZeroBaselineAreNotRecoveries() throws Exception {
        var result = AlertEvaluation.evaluate(spec(Period.LAST_WEEKDAY, Condition.RISE, 1, false), TODAY,
                w -> Map.of("汇总", w.start().equals(TODAY.minusDays(8)) ? BigDecimal.ZERO : BigDecimal.TEN));
        assertFalse(result.complete());
        assertFalse(result.matched());
        assertTrue(AlertEvaluation.evaluate(spec(Period.TODAY, Condition.EMPTY, 1, false), TODAY, w -> Map.of()).matched());
        assertFalse(AlertEvaluation.evaluate(spec(Period.TODAY, Condition.EMPTY, 1, false), TODAY,
                w -> Map.of("汇总", BigDecimal.ZERO)).matched());
        assertFalse(AlertEvaluation.evaluate(spec(Period.ALL, Condition.ABOVE, 1, false), TODAY,
                w -> Map.of("汇总", new BigDecimal("20"))).matched());
        assertTrue(AlertEvaluation.evaluate(spec(Period.ALL, Condition.BELOW, 1, false), TODAY,
                w -> Map.of("汇总", new BigDecimal("19.9999999999999999"))).matched());
    }

    @Test void robotRejectsOtherHostsSignsRetriesAndHidesCredentials() {
        assertTrue(ConfigurationTransport.protects("/community/metric-alert/channels"));
        var calls = new AtomicInteger();
        var channel = new MetricAlertChannel();
        var robot = new DingRobot(new SecretProtector("x".repeat(64)), request -> {
            assertEquals("oapi.dingtalk.com", request.uri().getHost());
            assertTrue(request.uri().getRawQuery().matches("access_token=.{32}&timestamp=[0-9]+&sign=.+"));
            return calls.incrementAndGet() == 1 ? new DingRobot.Reply(503, "") : new DingRobot.Reply(200, "{\"errcode\":0}");
        });
        var token = "a".repeat(32);
        String secret = "SEC" + "b".repeat(32);
        for (String url : List.of("https://example.org", DingRobot.ENDPOINT + token + "&sign=x", DingRobot.ENDPOINT + token + "#x")) {
            assertThrows(DEException.class, () -> robot.configure(channel, url, secret));
        }
        robot.configure(channel, DingRobot.ENDPOINT + token, secret);
        assertFalse(channel.getProtectedToken().contains(token));
        assertFalse(channel.getProtectedSecret().contains(secret));
        var checks = new AtomicInteger();
        assertTrue(robot.send(channel, "test", checks::incrementAndGet).sent());
        assertEquals(2, checks.get());
        assertThrows(SecurityException.class, () -> robot.send(channel, "test", () -> {throw new SecurityException();}));
        assertEquals(2, calls.get());
        var denied = new DingRobot(new SecretProtector("x".repeat(64)), r ->
                new DingRobot.Reply(200, "{\"errcode\":310000,\"errmsg\":\"sensitive\"}"));
        var response = denied.send(channel, "test", () -> {});
        assertFalse(response.sent());
        assertFalse(response.message().contains("sensitive"));
        assertTrue(response.message().contains("310000"));
        for (var entry : Map.of("keywords not in content", "指标告警", "ip not in whitelist", "出口 IP",
                "sign not match", "加签密钥", "invalid timestamp", "服务器时间").entrySet()) {
            var rejected = new DingRobot(new SecretProtector("x".repeat(64)), r ->
                    new DingRobot.Reply(200, "{\"errcode\":310000,\"errmsg\":\"" + entry.getKey() + token + "\"}"));
            var error = rejected.send(channel, "test", () -> {});
            assertFalse(error.sent());
            assertTrue(error.message().contains(entry.getValue()));
            assertFalse(error.message().contains(token));
        }
    }

    @Test void unreadableCredentialIsRejectedBeforeContactingDingTalk() {
        var channel = new MetricAlertChannel();
        var oldRobot = new DingRobot(new SecretProtector("a".repeat(64)), req -> fail("unexpected POST"));
        oldRobot.configure(channel, DingRobot.ENDPOINT + "a".repeat(32), "");
        var updated = new DingRobot(new SecretProtector("b".repeat(64)), req -> fail("unexpected POST"));
        var result = updated.send(channel, "test", () -> {});
        assertFalse(result.sent());
        assertTrue(result.message().contains("无法解密"));
        assertFalse(result.message().contains(channel.getProtectedToken()));
        channel.setProtectedToken("");
        assertTrue(updated.send(channel, "test", () -> {}).message().contains("生成钉钉请求"));
    }

    @Test void ambiguousDeliveryIsNotRetriedAndDoesNotLeakTransportOrResponseText() {
        var protector = new SecretProtector("x".repeat(64));
        var channel = new MetricAlertChannel();
        var token = "t".repeat(32);
        var sensitive = DingRobot.ENDPOINT + token;
        var dns = new java.net.ConnectException(sensitive);
        dns.initCause(new java.nio.channels.UnresolvedAddressException());
        Map<String, DingRobot.Transport> problems = Map.of(
                "DNS", r -> { throw dns; },
                "证书", r -> { throw new javax.net.ssl.SSLHandshakeException(sensitive); },
                "超时", r -> { throw new java.net.http.HttpTimeoutException(sensitive); },
                "通信中断", r -> { throw new java.io.IOException(sensitive); },
                "格式异常", r -> new DingRobot.Reply(200, "<html>" + sensitive + "</html>"),
                "HTTP 403", r -> new DingRobot.Reply(403, sensitive));
        problems.forEach((hint, transport) -> {
            var calls = new AtomicInteger();
            var robot = new DingRobot(protector, request -> {
                calls.incrementAndGet();
                return transport.post(request);
            });
            robot.configure(channel, sensitive, "");
            var result = robot.send(channel, "test", () -> {});
            assertFalse(result.sent());
            assertTrue(result.message().contains(hint), result.message());
            assertFalse(result.message().contains(token));
            assertEquals(1, calls.get());
        });
    }

    @Test void accessAndOwnershipAreMandatory() {
        var access = mock(EnterpriseAccessService.class);
        when(access.forbidden()).thenCallRealMethod();
        var channels = mock(MetricAlertChannelRepository.class);
        var service = new AlertService(null, channels, null, access, null, null);
        assertThrows(DEException.class, service::admin);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 2L, false, false, "session", true));
        assertThrows(DEException.class, service::admin);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 2L, true, false, "session", true, true));
        assertThrows(DEException.class, service::admin);
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(1L, 2L, false, true, "session", true));
        var channel = new MetricAlertChannel();
        channel.setOrgId(3L);
        channel.setOwnerId(1L);
        when(channels.findById(5L)).thenReturn(Optional.of(channel));
        assertThrows(DEException.class, () -> service.channel(5L));
        channel.setOrgId(2L);
        channel.setOwnerId(99L);
        assertThrows(DEException.class, () -> service.channel(5L));
        channel.setOwnerId(1L);
        assertSame(channel, service.channel(5L));
    }

    @Test void overdueRuleWaitsForTodaysScheduleAfterDowntime() {
        var rules = mock(MetricAlertRuleRepository.class);
        var rule = new MetricAlertRule();
        rule.setEnabled(true);
        rule.setLeaseUntil(0L);
        rule.setNextAt(1L);
        rule.setSpecJson(JsonUtil.toJSONString(spec(Period.YESTERDAY, Condition.ABOVE, 1, false)).toString());
        when(rules.lockById(1L)).thenReturn(Optional.of(rule));
        var service = new AlertService(rules, null, null, null, null, null);
        var eight = TODAY.atTime(8, 0).atZone(java.time.ZoneId.systemDefault());
        assertNull(service.claim(1L, eight.toInstant().toEpochMilli()));
        assertEquals(eight.plusHours(1).toInstant().toEpochMilli(), rule.getNextAt());
    }

    @Test void disabledChangedAndExpiredClaimsCannotSend() {
        var rule = new MetricAlertRule();
        var claim = new MetricAlertRule();
        rule.setGeneration(1L);
        claim.setGeneration(1L);
        rule.setEnabled(true);
        rule.setLeaseUntil(200L);
        assertTrue(AlertService.current(rule, claim, 100L));
        assertFalse(AlertService.current(rule, claim, 200L));
        rule.setEnabled(false);
        assertFalse(AlertService.current(rule, claim, 100L));
        rule.setEnabled(true);
        rule.setGeneration(2L);
        assertFalse(AlertService.current(rule, claim, 100L));
    }

    @Test void disabledOwnerPreventsQueryAndClearsIdentity() {
        var access = mock(EnterpriseAccessService.class);
        var service = mock(AlertService.class);
        var query = mock(AlertQuery.class);
        var ding = mock(DingRobot.class);
        var scheduler = new AlertScheduler(null, null, service, query, access, null, ding);
        var rule = new MetricAlertRule();
        rule.setFiring(true);
        when(access.authenticate(any())).thenThrow(new SecurityException());
        scheduler.execute(rule);
        verifyNoInteractions(query, ding);
        verify(service).finish(eq(rule), argThat(result -> "ERROR".equals(result.outcome())), eq(true));
        assertNull(EnterpriseIdentityContext.get());
        assertNull(V3UserUtil.getUid());
    }

    @Test void successfulDeliveryAndRecoveryRequireFreshAuthorization() throws Exception {
        var access = mock(EnterpriseAccessService.class);
        var service = mock(AlertService.class);
        var query = mock(AlertQuery.class);
        var channel = new MetricAlertChannel();
        var identity = new EnterpriseIdentityContext.Identity(1L, 2L, false, true, null, true);
        var user = new UserEntity();
        user.setEnabled(true);
        var actor = new EnterpriseAccessService.AuthenticatedActor(identity, user);
        when(access.authenticate(any())).thenReturn(actor);
        when(service.channel(15L)).thenReturn(channel);
        var calls = new AtomicInteger();
        var ding = new DingRobot(new SecretProtector("x".repeat(64)), r -> {
            assertEquals(1L, V3UserUtil.getUid());
            assertEquals(identity, EnterpriseIdentityContext.requireVerifiedActor());
            calls.incrementAndGet();
            return new DingRobot.Reply(200, "{\"errcode\":0}");
        });
        ding.configure(channel, DingRobot.ENDPOINT + "c".repeat(32), "");
        var scheduler = new AlertScheduler(null, null, service, query, access, mock(UserSecurityRepository.class), ding);
        var input = spec(Period.YESTERDAY, Condition.ABOVE, 1, false);
        var rule = new MetricAlertRule();
        rule.setChartId(11L);
        rule.setOwnerId(1L);
        rule.setOrgId(2L);
        rule.setChannelId(15L);
        rule.setSpecJson(JsonUtil.toJSONString(input).toString());
        rule.setFiring(false);
        var alarm = new AlertQuery.Sample(4L, "日报", new AlertEvaluation(true, true, "命中"), null, 1);
        var recovery = new AlertQuery.Sample(4L, "日报", new AlertEvaluation(false, true, "恢复"), null, 1);
        when(query.sample(eq(input), any())).thenReturn(alarm, recovery, alarm);
        scheduler.execute(rule);
        verify(service).finish(eq(rule), argThat(r -> r.outcome().equals("TRIGGERED")), eq(true));
        rule.setFiring(true);
        scheduler.execute(rule);
        verify(service).finish(eq(rule), argThat(r -> r.outcome().equals("RECOVERED")), eq(false));
        doThrow(new SecurityException()).when(query).recheck(11L, alarm);
        scheduler.execute(rule);
        verify(service).finish(eq(rule), argThat(r -> r.outcome().equals("ERROR")), eq(true));
        assertEquals(2, calls.get());
        assertNull(EnterpriseIdentityContext.get());
        assertNull(V3UserUtil.getUid());
    }
}
