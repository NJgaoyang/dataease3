package io.dataease.ai.scene.report;

import io.dataease.visualization.server.DataVisualizationServer;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class AiReportBeanGraphTest {
    @Test void nativeCanvasAndAiQueryServicesStartWithoutCircularReferences() {
        var actual=List.<Class<?>>of(AiReportCombinationCanvasService.class,AiReportCompareService.class,
                AiReportPreviewService.class,AiReportDraftService.class,DataVisualizationServer.class);
        try(var context=new AnnotationConfigApplicationContext()){
            context.getDefaultListableBeanFactory().setAllowCircularReferences(false);
            var dependencies=new HashSet<Class<?>>();
            for(var bean:actual){
                context.register(bean);
                for(var constructor:bean.getConstructors())dependencies.addAll(Arrays.asList(constructor.getParameterTypes()));
                for(var field:bean.getDeclaredFields())
                    if(field.isAnnotationPresent(Resource.class)||field.isAnnotationPresent(Autowired.class))
                        dependencies.add(field.getType());
            }
            for(var dependency:dependencies){
                if(dependency==ObjectProvider.class||actual.stream().anyMatch(dependency::isAssignableFrom))continue;
                context.getBeanFactory().registerSingleton(dependency.getName(),mock(dependency));
            }
            context.refresh();
            var canvas=context.getBean(DataVisualizationServer.class);
            var provider=(ObjectProvider<?>)ReflectionTestUtils.getField(canvas,"aiCombinationCanvas");
            assertNotNull(provider);
            assertSame(context.getBean(AiReportCombinationCanvasService.class),provider.getObject());
            assertNotNull(context.getBean(AiReportDraftService.class));
        }
    }
}
