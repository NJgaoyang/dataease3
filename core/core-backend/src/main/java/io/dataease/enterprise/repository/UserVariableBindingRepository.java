package io.dataease.enterprise.repository;
import io.dataease.enterprise.domain.UserVariableBindingEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface UserVariableBindingRepository extends JpaRepository<UserVariableBindingEntity,Long>{List<UserVariableBindingEntity> findByUserId(Long userId);List<UserVariableBindingEntity> findByUserIdIn(Collection<Long> userIds);void deleteByUserId(Long userId);void deleteByVariableId(Long variableId);}
