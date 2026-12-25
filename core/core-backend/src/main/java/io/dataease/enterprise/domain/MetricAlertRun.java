package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Comment;

@Getter
@Setter
@Entity
@Comment("指标告警执行与通知记录")
@Table(name = "de_metric_alert_run")
public class MetricAlertRun {
    @Id
    @Column(name = "id", nullable = false)
    private Long id;
    @Column(name = "owner_id", nullable = false)
    private Long ownerId;
    @Column(name = "org_id", nullable = false)
    private Long orgId;
    @Column(name = "rule_id", nullable = false)
    private Long ruleId;
    @Column(name = "rule_name", nullable = false, length = 80)
    private String ruleName;
    @Column(name = "executed_at", nullable = false)
    private Long executedAt;
    @Column(name = "outcome", nullable = false, length = 32)
    private String outcome;
    @Column(name = "detail", nullable = false, length = 1600)
    private String detail;
}
