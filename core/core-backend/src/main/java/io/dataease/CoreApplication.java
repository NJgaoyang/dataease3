package io.dataease;

import com.ulisesbocchio.jasyptspringboot.annotation.EnableEncryptableProperties;
import io.dataease.listener.EhCacheStartListener;
import io.dataease.standalone.StandalonePaths;
import io.dataease.utils.ConfigUtils;
import io.dataease.constant.StaticResourceConstants;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableCaching
@EnableScheduling
@EnableJpaRepositories(basePackages = "io.dataease")
@EnableEncryptableProperties
public class CoreApplication {

    public static void main(String[] args) {
        System.setProperty("AMAZON_REDSHIFT_JDBC_INI_FILE", "null");
        StandalonePaths.prepare();
        SpringApplication context = new SpringApplication(CoreApplication.class);
        context.addInitializers(applicationContext -> {
            var environment = applicationContext.getEnvironment();
            StandalonePaths.configureRuntimePaths(environment);
            ConfigUtils.configure(environment);
            StaticResourceConstants.configurePaths();
            StandalonePaths.configureExcelDirectory(environment.getProperty("dataease.path.excel"));
        });
        context.addInitializers(new EhCacheStartListener());
        context.run(args);
    }
}
