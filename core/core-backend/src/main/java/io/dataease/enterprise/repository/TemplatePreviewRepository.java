package io.dataease.enterprise.repository;

import io.dataease.enterprise.domain.TemplatePreviewEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TemplatePreviewRepository extends JpaRepository<TemplatePreviewEntity, Long> {
    long countByUserIdAndConsumedFalseAndExpiresAtGreaterThan(Long userId, long timestamp);
}
