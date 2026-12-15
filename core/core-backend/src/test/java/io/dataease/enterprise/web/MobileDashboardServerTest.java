package io.dataease.enterprise.web;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.enterprise.security.EnterpriseApiAuthorizationInterceptor;
import io.dataease.enterprise.security.EnterpriseIdentityContext;
import io.dataease.enterprise.service.MobileDashboardService;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.exception.GlobalExceptionHandler;
import io.dataease.result.ResultResponseBodyAdvice;
import io.dataease.utils.WhitelistUtils;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MobileDashboardServerTest extends MessageSourceTestSupport {
    @Test void sessionRequiredAndLongIdsRemainStrings() throws Exception {
        var service=mock(MobileDashboardService.class);
        var item=new MobileDashboardService.Dashboard("7534457799065997312","报表");
        when(service.list()).thenReturn(java.util.List.of(item));
        when(service.requireDashboard(7534457799065997312L)).thenReturn(item);
        var mvc=MockMvcBuilders.standaloneSetup(new MobileDashboardServer(service))
                .addInterceptors(new EnterpriseApiAuthorizationInterceptor(mock(ResourceAuthorizationService.class)))
                .setControllerAdvice(new GlobalExceptionHandler(),new ResultResponseBodyAdvice()).build();
        String path="/community/mobile/dashboards";
        Object old=ReflectionTestUtils.getField(WhitelistUtils.class,"contextPath");
        try {
            ReflectionTestUtils.setField(WhitelistUtils.class,"contextPath","/bi");
            assertFalse(WhitelistUtils.match("/de2api"+path));
            EnterpriseIdentityContext.clear();
            mvc.perform(get(path).header("X-DE-Error-Contract","2")).andExpect(status().isUnauthorized());
            verifyNoInteractions(service);
            EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(7L,10L,false,false,"s",true));
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                    .andExpect(jsonPath("$.code").value(0))
                    .andExpect(jsonPath("$.data[0].id").isString())
                    .andExpect(jsonPath("$.data[0].id").value(item.id()))
                    .andExpect(jsonPath("$.data[0].name").value(item.name()));
            mvc.perform(get(path+"/"+item.id())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.id").value(item.id()));
        } finally {
            EnterpriseIdentityContext.clear();
            ReflectionTestUtils.setField(WhitelistUtils.class,"contextPath",old);
        }
    }
}
