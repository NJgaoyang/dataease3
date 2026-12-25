package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Comment;

@Getter
@Setter
@Entity
@Comment("指标告警规则与调度租约")
@Table(name = "de_metric_alert_rule")
public class MetricAlertRule {
    @Id
    @Column(name = "id", nullable = false)
    private Long id;
    @Column(name = "owner_id", nullable = false)
    private Long ownerId;
    @Column(name = "org_id", nullable = false)
    private Long orgId;
    @Column(name = "chart_id", nullable = false)
    private Long chartId;
    @Column(name = "channel_id", nullable = false)
    private Long channelId;
    @Column(name = "spec_json", nullable = false, length = 3000)
    private String specJson;
    @Column(name = "enabled", nullable = false)
    private Boolean enabled;
    @Column(name = "firing", nullable = false)
    private Boolean firing;
    @Column(name = "next_at", nullable = false)
    private Long nextAt;
    @Column(name = "lease_until", nullable = false)
    private Long leaseUntil;
    @Column(name = "generation", nullable = false)
    private Long generation;
}
