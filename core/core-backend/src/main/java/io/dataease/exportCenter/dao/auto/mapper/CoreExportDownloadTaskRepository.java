package io.dataease.exportCenter.dao.auto.mapper;

import io.dataease.exportCenter.dao.auto.entity.CoreExportDownloadTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * <p>
 * 下载任务列表 Mapper 接口
 * </p>
 *
 * @author fit2cloud
 * @since 2025-06-16
 */

public interface CoreExportDownloadTaskRepository extends JpaRepository<CoreExportDownloadTask, String>, JpaSpecificationExecutor<CoreExportDownloadTask> {
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically=true)
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Query("delete from CoreExportDownloadTask t where t.id=:id and t.createTime=:created")
    int consume(@org.springframework.data.repository.query.Param("id") String id,@org.springframework.data.repository.query.Param("created") Long created);

}
