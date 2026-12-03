package io.dataease.standalone;

import io.dataease.constant.AuthConstant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcRegistrations;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;

/** Keep the original controller routes and expose their gateway-compatible aliases. */
@Configuration
@ConditionalOnProperty(name = "dataease.standalone.web.enabled", havingValue = "true", matchIfMissing = true)
public class StandaloneApiMappings {
    @Bean
    WebMvcRegistrations standaloneApiRegistrations() {
        return new WebMvcRegistrations() {
            @Override
            public RequestMappingHandlerMapping getRequestMappingHandlerMapping() {
                return new ApiMapping();
            }
        };
    }

    static class ApiMapping extends RequestMappingHandlerMapping {
        @Override
        protected RequestMappingInfo getMappingForMethod(Method method, Class<?> handlerType) {
            RequestMappingInfo info = super.getMappingForMethod(method, handlerType);
            if (info == null || !handlerType.getName().startsWith("io.dataease.")
                    || !(AnnotatedElementUtils.hasAnnotation(handlerType, RestController.class)
                    || AnnotatedElementUtils.hasAnnotation(method, ResponseBody.class))) return info;

            String prefix = AuthConstant.DE_API_PREFIX;
            var paths = new LinkedHashSet<>(info.getPatternValues());
            for (String path : info.getPatternValues()) {
                if (path.isEmpty() || "/".equals(path) || path.equals(prefix)
                        || path.startsWith(prefix + "/") || path.startsWith("/casbi/")
                        || path.startsWith("/oidcbi/")) continue;
                paths.add(prefix + (path.startsWith("/") ? path : "/" + path));
            }
            if (paths.equals(info.getPatternValues())) return info;
            return info.mutate().paths(paths.toArray(String[]::new))
                    .options(getBuilderConfiguration()).build();
        }
    }
}
