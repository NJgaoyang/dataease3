package io.dataease.job.schedule;


import io.dataease.datasource.manage.DatasourceSyncManage;
import io.dataease.utils.CommonBeanFactory;
import org.quartz.JobExecutionContext;

public class ExtractDataJob extends DeScheduleJob {

    @Override
    void businessExecute(JobExecutionContext context) {
        DatasourceSyncManage datasourceSyncManage = java.util.Objects.requireNonNull(CommonBeanFactory.getBean(DatasourceSyncManage.class));
        datasourceSyncManage.extractData(datasetTableId, taskId, context);
    }

}
