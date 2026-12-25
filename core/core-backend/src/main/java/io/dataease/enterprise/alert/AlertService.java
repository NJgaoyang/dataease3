package io.dataease.enterprise.alert;

import io.dataease.enterprise.domain.MetricAlertChannel;
import io.dataease.enterprise.domain.MetricAlertRule;
import io.dataease.enterprise.domain.MetricAlertRun;
import io.dataease.enterprise.repository.MetricAlertChannelRepository;
import io.dataease.enterprise.repository.MetricAlertRuleRepository;
import io.dataease.enterprise.repository.MetricAlertRunRepository;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.utils.IDUtils;
import io.dataease.utils.JsonUtil;
import io.dataease.utils.ServletUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;

import static io.dataease.enterprise.alert.AlertSpec.*;

@Service
@RequiredArgsConstructor
public class AlertService {
    private final MetricAlertRuleRepository rules;
    private final MetricAlertChannelRepository channels;
    private final MetricAlertRunRepository runs;
    private final EnterpriseAccessService access;
    private final DingRobot ding;
    private final AlertQuery query;

    public record ChannelInput(String name, String webhook, String secret) {
        @Override public String toString() { return "ChannelInput[redacted]"; }
    }
    public record Channel(String id, String name, boolean signed) {}
    public record Rule(String id, AlertSpec spec, boolean enabled, boolean firing, long nextAt) {}
    public record Run(String name, String outcome, long executedAt, String detail) {}
    public record Overview(String zone, List<Rule> rules, List<Channel> channels, List<Run> runs) {}
    public record Feedback(String outcome, String detail) {}

    public EnterpriseIdentityContext.Identity admin() {
        var actor = EnterpriseIdentityContext.requireVerifiedActor();
        if (MobileReportAccess.restricted() || ServletUtils.isEmbeddedRequest()
                || !(actor.systemAdmin() || actor.organizationAdmin())) throw access.forbidden();
        return actor;
    }

    private void owned(Long owner, Long org) {
        var actor = admin();
        if (!Objects.equals(actor.userId(), owner) || !Objects.equals(actor.organizationId(), org)) throw access.forbidden();
    }

    public Overview overview() {
        var actor = admin();
        var list = rules.findByOwnerIdAndOrgIdOrderByIdDesc(actor.userId(), actor.organizationId());
        var robots = channels.findByOwnerIdAndOrgIdOrderByIdDesc(actor.userId(), actor.organizationId());
        var history = runs.findTop100ByOwnerIdAndOrgIdOrderByExecutedAtDesc(actor.userId(), actor.organizationId());
        return new Overview(ZoneId.systemDefault().getId(),
                list.stream().map(r -> new Rule(r.getId().toString(), spec(r), r.getEnabled(), r.getFiring(), r.getNextAt())).toList(),
                robots.stream().map(c -> new Channel(c.getId().toString(), c.getChannelName(),
                        !c.getProtectedSecret().isBlank())).toList(),
                history.stream().map(r -> new Run(r.getRuleName(), r.getOutcome(), r.getExecutedAt(), r.getDetail())).toList());
    }

    static AlertSpec spec(MetricAlertRule rule) {
        return JsonUtil.parseObject(rule.getSpecJson(), AlertSpec.class);
    }

    public void addChannel(ChannelInput input) {
        var actor = admin();
        check(input.name() != null && !input.name().isBlank() && input.name().length() <= 80);
        var channel = new MetricAlertChannel();
        channel.setId(IDUtils.snowID());
        channel.setOwnerId(actor.userId());
        channel.setOrgId(actor.organizationId());
        channel.setChannelName(input.name().trim());
        ding.configure(channel, input.webhook(), input.secret());
        channels.save(channel);
    }

    MetricAlertChannel channel(Long id) {
        var channel = channels.findById(id).orElseThrow(access::forbidden);
        owned(channel.getOwnerId(), channel.getOrgId());
        return channel;
    }

    private void lockChannel(Long id) {
        var channel = channels.lockById(id).orElseThrow(access::forbidden);
        owned(channel.getOwnerId(), channel.getOrgId());
    }

    @Transactional
    public void removeChannel(Long id) {
        admin();
        lockChannel(id);
        if (rules.existsByChannelId(id)) throw DEException.of(ErrorCategory.CONFLICT, "i18n_metric_channel_used");
        channels.deleteById(id);
    }

    public Feedback testChannel(Long id) {
        admin();
        var channel = channel(id);
        var delivery = ding.send(channel, "【BI 指标告警】钉钉群机器人连接测试，不包含报表数据。",
                () -> access.requireFreshActor(admin()));
        return new Feedback(delivery.sent() ? "SENT" : "SEND_FAILED", delivery.message());
    }

    private MetricAlertRule lockRule(Long id) {
        var rule = rules.lockById(id).orElseThrow(access::forbidden);
        owned(rule.getOwnerId(), rule.getOrgId());
        return rule;
    }

    @Transactional
    public void save(Long ruleId, AlertSpec input) {
        var actor = admin();
        input.validate();
        query.validate(input);
        lockChannel(id(input.channelId()));
        var rule = ruleId == null ? new MetricAlertRule() : lockRule(ruleId);
        if (ruleId == null) {
            rule.setId(IDUtils.snowID());
            rule.setOwnerId(actor.userId());
            rule.setOrgId(actor.organizationId());
            rule.setEnabled(true);
        }
        rule.setSpecJson(JsonUtil.toJSONString(input).toString());
        rule.setChannelId(id(input.channelId()));
        rule.setChartId(id(input.chartId()));
        rule.setFiring(false);
        resetSchedule(rule, input);
        if (ruleId == null) rules.save(rule);
    }

    private static void resetSchedule(MetricAlertRule rule, AlertSpec input) {
        rule.setNextAt(input.next(ZonedDateTime.now()));
        rule.setGeneration(IDUtils.snowID());
        rule.setLeaseUntil(0L);
    }

    @Transactional
    public void enable(Long ruleId, boolean enabled) {
        admin();
        var rule = lockRule(ruleId);
        var input = spec(rule);
        if (enabled) query.validate(input);
        rule.setEnabled(enabled);
        resetSchedule(rule, input);
    }

    @Transactional
    public void removeRule(Long ruleId) {
        admin();
        rules.delete(lockRule(ruleId));
    }

    public Feedback preview(AlertSpec input) {
        var actor = admin();
        input.validate();
        channel(id(input.channelId()));
        try {
            var sample = query.sample(input, LocalDate.now());
            access.requireFreshActor(actor);
            var result = sample.evaluation();
            return new Feedback(result.matched() ? "TRIGGERED" : result.complete() ? "NORMAL" : "UNKNOWN",
                    sample.label() + "\n" + result.detail());
        } catch (DEException e) {
            throw e;
        } catch (Exception ex) {
            throw DEException.of(ErrorCategory.UPSTREAM, "i18n_metric_query_failed");
        }
    }

    @Transactional
    public MetricAlertRule claim(Long id, long now) {
        var rule = rules.lockById(id).orElse(null);
        if (rule == null || !rule.getEnabled() || rule.getNextAt() > now || rule.getLeaseUntil() >= now) return null;
        // After downtime, do not run yesterday's overdue job against today's incomplete window.
        var scheduled = spec(rule).scheduledToday(java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()));
        if (scheduled.toInstant().toEpochMilli() > now) {
            rule.setNextAt(scheduled.toInstant().toEpochMilli());
            return null;
        }
        rule.setLeaseUntil(now + 600_000L);
        rule.setGeneration(IDUtils.snowID());
        return rule;
    }

    static boolean current(MetricAlertRule rule, MetricAlertRule claim, long now) {
        return rule != null && rule.getEnabled() && Objects.equals(rule.getGeneration(), claim.getGeneration())
                && rule.getLeaseUntil() > now;
    }

    void requireCurrent(MetricAlertRule claim) {
        if (!current(rules.findById(claim.getId()).orElse(null), claim, System.currentTimeMillis())) throw access.forbidden();
    }

    @Transactional
    public void finish(MetricAlertRule claim, Feedback result, boolean firing) {
        var rule = rules.lockById(claim.getId()).orElse(null);
        long now = System.currentTimeMillis();
        if (rule == null || !Objects.equals(rule.getGeneration(), claim.getGeneration())) return;
        var input = spec(rule);
        rule.setFiring(firing);
        rule.setNextAt(input.next(ZonedDateTime.now()));
        rule.setLeaseUntil(0L);
        var run = new MetricAlertRun();
        run.setId(IDUtils.snowID());
        run.setRuleId(rule.getId());
        run.setOwnerId(rule.getOwnerId());
        run.setOrgId(rule.getOrgId());
        run.setRuleName(input.name());
        run.setExecutedAt(now);
        run.setOutcome(result.outcome());
        run.setDetail(limit(result.detail(), 1599));
        runs.save(run);
    }

    static String limit(String value, int limit) {
        if (value.length() <= limit) return value;
        int end = Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit;
        return value.substring(0, end) + "…";
    }
}
