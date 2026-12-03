package io.dataease.enterprise.repository;
import io.dataease.enterprise.domain.UserSecurityEntity;
import org.springframework.data.jpa.repository.JpaRepository;
public interface UserSecurityRepository extends JpaRepository<UserSecurityEntity, Long> { }
