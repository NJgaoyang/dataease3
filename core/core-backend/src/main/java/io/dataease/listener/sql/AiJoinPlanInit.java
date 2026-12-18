package io.dataease.listener.sql;

import io.dataease.ai.dao.entity.CoreAiJoinPlan;
import io.dataease.initSql.Version;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class AiJoinPlanInit implements CoreSqlBlock {
    private final AiConfigurationInit schema;
    public AiJoinPlanInit(JdbcTemplate jdbc, EntityManagerFactory factory, EntityManager em,
                          PlatformTransactionManager manager) {
        schema = new AiConfigurationInit(jdbc, factory, em, manager);
    }
    @Override public Version getVersion() { return new Version("2.65"); }
    @Override public void execute() {
        schema.create(CoreAiJoinPlan.class);
        schema.index("core_ai_join_plan", "idx_ai_join_owner", "owner_id,org_id,created_at", false);
    }
}
