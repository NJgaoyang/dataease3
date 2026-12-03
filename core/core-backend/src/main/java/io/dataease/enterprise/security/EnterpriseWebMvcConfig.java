package io.dataease.enterprise.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
public class EnterpriseWebMvcConfig implements WebMvcConfigurer {
    private final EnterpriseApiAuthorizationInterceptor interceptor;
    public EnterpriseWebMvcConfig(EnterpriseApiAuthorizationInterceptor interceptor){this.interceptor=interceptor;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(interceptor).order(100);}
}
