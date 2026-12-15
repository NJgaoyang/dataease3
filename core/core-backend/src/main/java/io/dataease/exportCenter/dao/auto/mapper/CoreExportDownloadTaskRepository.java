package io.dataease.exportCenter.dao.auto.mapper;

import io.dataease.exportCenter.dao.auto.entity.CoreExportDownloadTask;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

/**
 * <p>
 * 下载任务列表 Mapper 接口
 * </p>
 *
 * @author fit2cloud
 * @since 2025-06-16
 */

public interface CoreExportDownloadTaskRepository extends JpaRepository<CoreExportDownloadTask, String>, JpaSpecificationExecutor<CoreExportDownloadTask> {
    String EXPIRED = "t.createTime + t.validTime * 60000L < :now";

    @Query("select t.id from CoreExportDownloadTask t where " + EXPIRED + " order by t.id")
    List<String> expiredIds(@Param("now") long now, Pageable page);

    @Modifying
    @Transactional
    @Query("delete from CoreExportDownloadTask t where t.id in :ids and " + EXPIRED)
    int deleteExpired(@Param("ids") List<String> ids, @Param("now") long now);

    @Modifying(flushAutomatically=true)
    @Transactional
    @Query("delete from CoreExportDownloadTask t where t.id=:id and t.createTime=:created")
    int consume(@Param("id") String id,@Param("created") Long created);

}
