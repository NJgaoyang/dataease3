package io.dataease.listener.sql;

import io.dataease.enterprise.domain.MetricAlertChannel;
import io.dataease.enterprise.domain.MetricAlertRule;
import io.dataease.enterprise.domain.MetricAlertRun;
import io.dataease.initSql.Version;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class MetricAlertInit implements CoreSqlBlock {
    private final AiConfigurationInit schema;

    public MetricAlertInit(JdbcTemplate jdbc, EntityManagerFactory factory, EntityManager em,
                           PlatformTransactionManager manager) {
        schema = new AiConfigurationInit(jdbc, factory, em, manager);
    }

    @Override
    public Version getVersion() { return new Version("2.66"); }

    @Override
    public void execute() {
        schema.create(MetricAlertChannel.class);
        schema.create(MetricAlertRule.class);
        schema.create(MetricAlertRun.class);
        schema.index("de_metric_alert_rule", "idx_metric_due", "enabled,next_at", false);
        schema.index("de_metric_alert_run", "idx_metric_history", "owner_id,org_id,executed_at", false);
        schema.index("de_metric_alert_run", "idx_metric_time", "executed_at", false);
    }
}
