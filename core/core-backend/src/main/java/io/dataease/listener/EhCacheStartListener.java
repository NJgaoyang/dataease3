package io.dataease.listener;


import io.dataease.standalone.StandalonePaths;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

public class EhCacheStartListener implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext applicationContext) {
        String property = applicationContext.getEnvironment().getProperty("dataease.login_timeout", String.class, "480");
        System.setProperty("dataease.login_timeout", property);

        String defaultEhcache = StandalonePaths.home().resolve("data/cache/ehcache").toString();
        String ehcache = applicationContext.getEnvironment()
                .getProperty("dataease.path.ehcache", defaultEhcache);
        System.setProperty("dataease.path.ehcache", ehcache);
    }
}
