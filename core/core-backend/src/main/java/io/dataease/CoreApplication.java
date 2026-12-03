package io.dataease;

import com.ulisesbocchio.jasyptspringboot.annotation.EnableEncryptableProperties;
import io.dataease.listener.EhCacheStartListener;
import io.dataease.standalone.StandalonePaths;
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
        context.addInitializers(applicationContext ->
                StandalonePaths.configureExcelDirectory(applicationContext.getEnvironment().getProperty("dataease.path.excel")));
        context.addInitializers(new EhCacheStartListener());
        context.run(args);
    }
}
