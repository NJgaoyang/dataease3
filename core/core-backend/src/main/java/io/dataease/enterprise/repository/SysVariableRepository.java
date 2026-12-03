package io.dataease.enterprise.repository;
import io.dataease.enterprise.domain.SysVariableEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
public interface SysVariableRepository extends JpaRepository<SysVariableEntity,Long>{Optional<SysVariableEntity> findByName(String name);}
