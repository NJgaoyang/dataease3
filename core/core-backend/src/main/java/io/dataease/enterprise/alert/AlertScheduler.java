package io.dataease.enterprise.alert;

import io.dataease.enterprise.domain.MetricAlertRule;
import io.dataease.enterprise.repository.MetricAlertRuleRepository;
import io.dataease.enterprise.repository.MetricAlertRunRepository;
import io.dataease.enterprise.repository.UserSecurityRepository;
import io.dataease.enterprise.security.*;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.dataease.enterprise.alert.AlertService.*;

@Component
@RequiredArgsConstructor
public class AlertScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(AlertScheduler.class);
    private final MetricAlertRuleRepository rules;
    private final MetricAlertRunRepository runs;
    private final AlertService service;
    private final AlertQuery query;
    private final EnterpriseAccessService access;
    private final UserSecurityRepository security;
    private final DingRobot ding;
    @Value("${dataease.sso.web-base-url:}")
    private String baseUrl;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("metric-alert").factory());
    private final AtomicBoolean active = new AtomicBoolean();
    private volatile boolean ready;

    @EventListener(ApplicationReadyEvent.class)
    public void ready() { ready = true; }

    @PreDestroy
    public void stop() {
        ready = false;
        worker.shutdownNow();
    }

    @Scheduled(fixedDelay = 30000)
    public void poll() {
        if (!ready || !active.compareAndSet(false, true)) return;
        worker.execute(() -> {
            try {
                long now = System.currentTimeMillis();
                for (var item : rules.findTop20ByEnabledTrueAndNextAtLessThanEqualAndLeaseUntilLessThanOrderByNextAtAsc(now, now)) {
                    if (!ready || Thread.currentThread().isInterrupted()) break;
                    try {
                        var claim = service.claim(item.getId(), System.currentTimeMillis());
                        if (claim != null) execute(claim);
                    } catch (Exception ex) {
                        LOG.warn("Metric alert {} failed: {}", item.getId(), ex.getClass().getSimpleName());
                    }
                }
            } catch (Exception ex) {
                LOG.warn("Metric alert polling failed: {}", ex.getClass().getSimpleName());
            } finally {
                active.set(false);
            }
        });
    }

    @Scheduled(initialDelay = 120000, fixedDelay = 3600000)
    public void clean() {
        if (ready) runs.deleteTop500ByExecutedAtLessThan(System.currentTimeMillis() - Duration.ofDays(90).toMillis());
    }

    private EnterpriseAccessService.AuthenticatedActor owner(MetricAlertRule rule) {
        var user = access.authenticate(new EnterpriseJwtService.Claims(rule.getOwnerId(), rule.getOrgId(),
                null, Long.MAX_VALUE, true, false));
        if (!(user.identity().systemAdmin() || user.identity().organizationAdmin())
                || security.findById(rule.getOwnerId()).map(s -> s.isMustChangePassword()).orElse(false)) {
            throw access.forbidden();
        }
        return user;
    }

    void execute(MetricAlertRule rule) {
        boolean firing = rule.getFiring();
        Feedback result;
        try {
            var actor = owner(rule);
            var identity = actor.identity();
            EnterpriseIdentityContext.set(identity);
            V3UserUtil.setUid(identity.userId());
            V3UserUtil.setUser(new V3BaseUser(identity.userId(), identity.organizationId(), actor.user().getAccount(),
                    actor.user().getName(), actor.user().isEnabled()));
            V3UserUtil.setSystemAdmin(identity.systemAdmin());
            var spec = spec(rule);
            var channel = service.channel(rule.getChannelId());
            var sample = query.sample(spec, LocalDate.now());
            var evaluation = sample.evaluation();
            boolean recovering = firing && evaluation.complete() && !evaluation.matched();
            String detail = limit(sample.label(), 200) + "\n" + evaluation.detail();
            if (evaluation.matched() || recovering && spec.recovery()) {
                String title = recovering ? "【BI 指标告警恢复】" : "【BI 指标告警】";
                String link = baseUrl != null && baseUrl.startsWith("https://")
                        ? "\n查看报表 " + baseUrl.replaceAll("/+$", "") + "/#/panel/index?dvId=" + sample.dashboard() : "";
                String content = title + spec.name() + "\n" + limit(detail, 1500) + link;
                var delivery = ding.send(channel, content, () -> {
                    service.requireCurrent(rule);
                    if (!owner(rule).identity().equals(identity)) throw access.forbidden();
                    query.recheck(rule.getChartId(), sample);
                });
                result = new Feedback(delivery.sent() ? recovering ? "RECOVERED" : "TRIGGERED" : "SEND_FAILED",
                        delivery.message() + "\n" + detail);
                if (delivery.sent()) firing = evaluation.matched();
            } else {
                if (recovering) firing = false;
                result = new Feedback(evaluation.complete() ? "NORMAL" : "UNKNOWN", detail);
            }
        } catch (Exception ex) {
            LOG.warn("Metric alert {} could not be evaluated: {}", rule.getId(), ex.getClass().getSimpleName());
            result = new Feedback("ERROR", "检查账号权限、已发布图表、字段及数据源");
        } finally {
            V3UserUtil.clear();
            EnterpriseIdentityContext.clear();
        }
        service.finish(rule, result, firing);
    }
}
