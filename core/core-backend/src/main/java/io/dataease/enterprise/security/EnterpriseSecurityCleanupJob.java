package io.dataease.enterprise.security;

import io.dataease.enterprise.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bounds security/audit persistence for a long-running standalone node.
 * Active sessions are never removed; expired sessions stay for a configurable
 * retention window so administrators can still review recent login history.
 */
@Component
public class EnterpriseSecurityCleanupJob {
    private static final Logger log=LoggerFactory.getLogger(EnterpriseSecurityCleanupJob.class);

    private final UserSessionRepository sessions;
    private final MfaChallengeRepository mfaChallenges;
    private final AuditLogRepository auditLogs;
    private final long sessionRetentionMs;
    private final long auditRetentionMs;

    public EnterpriseSecurityCleanupJob(UserSessionRepository sessions,
                                        MfaChallengeRepository mfaChallenges,
                                        AuditLogRepository auditLogs,
                                        @Value("${dataease.security.cleanup.session-retention-ms:604800000}") long sessionRetentionMs,
                                        @Value("${dataease.security.cleanup.audit-retention-ms:15552000000}") long auditRetentionMs){
        this.sessions=sessions;
        this.mfaChallenges=mfaChallenges;
        this.auditLogs=auditLogs;
        this.sessionRetentionMs=Math.max(86_400_000L,sessionRetentionMs);
        this.auditRetentionMs=Math.max(2_592_000_000L,auditRetentionMs);
    }

    @Scheduled(
            initialDelayString="${dataease.security.cleanup.initial-delay-ms:300000}",
            fixedDelayString="${dataease.security.cleanup.fixed-delay-ms:3600000}"
    )
    @Transactional
    public void cleanup(){
        long now=System.currentTimeMillis();
        long challengesDeleted=mfaChallenges.deleteByExpiresAtLessThan(now);
        long sessionsDeleted=sessions.deleteByExpiresAtLessThan(now-sessionRetentionMs);
        long auditDeleted=auditLogs.deleteByCreatedAtLessThan(now-auditRetentionMs);
        if(challengesDeleted+sessionsDeleted+auditDeleted>0){
            log.info("Enterprise security cleanup: mfa={}, sessions={}, audit={}",
                    challengesDeleted,sessionsDeleted,auditDeleted);
        }
    }
}
