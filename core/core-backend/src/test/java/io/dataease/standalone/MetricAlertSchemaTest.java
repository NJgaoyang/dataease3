package io.dataease.standalone;

import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.listener.sql.MetricAlertInit;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

class MetricAlertSchemaTest {
    @Test void upgradeAndFreshSchemaAreRetryable() throws Exception {
        for (boolean upgrade : new boolean[]{true, false}) {
            String url = "jdbc:h2:mem:metric" + upgrade + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
            try (var connection = java.sql.DriverManager.getConnection(url)) {
                var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                if (upgrade) {
                    StandaloneSchemaLifecycle.ensureMetricAlerts(connection);
                    jdbc.update("insert into de_metric_alert_channel values(1,2,3,'test','encrypted','')");
                    jdbc.execute("drop table de_metric_alert_rule");
                    StandaloneSchemaLifecycle.ensureMetricAlerts(connection);
                }
                var registry = new StandardServiceRegistryBuilder()
                        .applySetting("hibernate.connection.url", url)
                        .applySetting("hibernate.connection.driver_class", "org.h2.Driver")
                        .applySetting("hibernate.dialect", "org.hibernate.dialect.MySQLDialect")
                        .applySetting("hibernate.hbm2ddl.auto", upgrade ? "validate" : "none").build();
                try (var factory = new MetadataSources(registry).addAnnotatedClass(MetricAlertChannel.class)
                        .addAnnotatedClass(MetricAlertRule.class).addAnnotatedClass(MetricAlertRun.class)
                        .buildMetadata().buildSessionFactory(); var em = factory.createEntityManager()) {
                    var migration = new MetricAlertInit(jdbc, factory, em, null);
                    migration.execute();
                    migration.execute();
                    var repositories = new JpaRepositoryFactory(em);
                    assertEquals(upgrade ? 1 : 0, repositories.getRepository(MetricAlertChannelRepository.class)
                            .findByOwnerIdAndOrgIdOrderByIdDesc(2L, 3L).size());
                    var rules = repositories.getRepository(MetricAlertRuleRepository.class);
                    assertTrue(rules.findTop20ByEnabledTrueAndNextAtLessThanEqualAndLeaseUntilLessThanOrderByNextAtAsc(5L, 5L).isEmpty());
                    assertTrue(repositories.getRepository(MetricAlertRunRepository.class)
                            .findTop100ByOwnerIdAndOrgIdOrderByExecutedAtDesc(2L, 3L).isEmpty());
                } finally {
                    StandardServiceRegistryBuilder.destroy(registry);
                }
            }
        }
    }
}
