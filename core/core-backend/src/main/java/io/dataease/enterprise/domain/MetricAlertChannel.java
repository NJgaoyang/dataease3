package io.dataease.enterprise.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.Comment;

@Getter
@Setter
@Entity
@Comment("指标告警钉钉渠道，凭据加密保存")
@Table(name = "de_metric_alert_channel")
public class MetricAlertChannel {
    @Id
    @Column(name = "id", nullable = false)
    private Long id;
    @Column(name = "owner_id", nullable = false)
    private Long ownerId;
    @Column(name = "org_id", nullable = false)
    private Long orgId;
    @Column(name = "channel_name", nullable = false, length = 80)
    private String channelName;
    @Column(name = "protected_token", nullable = false, length = 1024)
    private String protectedToken;
    @Column(name = "protected_secret", nullable = false, length = 1024)
    private String protectedSecret;
}
