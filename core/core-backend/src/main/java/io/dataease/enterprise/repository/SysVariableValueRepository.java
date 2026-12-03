package io.dataease.enterprise.repository;
import io.dataease.enterprise.domain.SysVariableValueEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
public interface SysVariableValueRepository extends JpaRepository<SysVariableValueEntity,Long>{List<SysVariableValueEntity> findByVariableIdOrderByIdAsc(Long variableId);void deleteByVariableId(Long variableId);}
