package io.dataease.job.schedule;


import io.dataease.datasource.server.DatasourceServer;
import io.dataease.license.utils.LicenseUtil;
import io.dataease.utils.CommonBeanFactory;
import io.dataease.utils.LogUtil;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;


public class CheckDsStatusJob implements Job {

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        LogUtil.info("Begin to check ds status...");
        try {
            LicenseUtil.validate();
        } catch (Exception e) {
            LogUtil.error(e.getMessage(), e);
        }
        DatasourceServer datasourceServer = java.util.Objects.requireNonNull(CommonBeanFactory.getBean(DatasourceServer.class));
        datasourceServer.updateDatasourceStatus();
    }

}
