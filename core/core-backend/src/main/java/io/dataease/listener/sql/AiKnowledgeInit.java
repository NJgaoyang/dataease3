package io.dataease.listener.sql;

import io.dataease.ai.dao.entity.CoreAiKnowledgeProfile;
import io.dataease.initSql.Version;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Additive, retryable metadata migration; never reads or modifies existing business data. */
@Component
public class AiKnowledgeInit implements CoreSqlBlock {
    private final AiConfigurationInit schema;
    public AiKnowledgeInit(JdbcTemplate jdbc, EntityManagerFactory factory, EntityManager em, PlatformTransactionManager manager) {
        schema = new AiConfigurationInit(jdbc,factory,em,manager);
    }
    @Override public Version getVersion() { return new Version("2.63"); }
    @Override public void execute() { schema.create(CoreAiKnowledgeProfile.class); }
}
