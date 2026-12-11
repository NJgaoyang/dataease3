package io.dataease.enterprise.web;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.enterprise.service.ExternalLoginService;
import io.dataease.enterprise.security.ExternalLoginCredentials;
import io.dataease.exception.GlobalExceptionHandler;
import io.dataease.result.ResultResponseBodyAdvice;
import io.dataease.utils.WhitelistUtils;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ExternalLoginServerTest extends MessageSourceTestSupport {
    @Test void tokenAndExchangeUseNormalResponseEnvelopeAndNoStore() throws Exception {
        var service=mock(ExternalLoginService.class);
        when(service.token(eq("external-system"),any(),any()))
                .thenReturn(new ExternalLoginService.TokenResult("jwt",1796630400000L,3600));
        when(service.exchange(eq("ticket"),any()))
                .thenReturn(new ExternalLoginService.ExchangeResult("jwt",1796630400000L,3600,"/preview"));
        when(service.exchange(eq("bad"),any())).thenThrow(ExternalLoginCredentials.denied());
        var mvc=MockMvcBuilders.standaloneSetup(new ExternalLoginServer(service))
                .setControllerAdvice(new GlobalExceptionHandler(),new ResultResponseBodyAdvice()).build();
        mvc.perform(post("/tpa/wechat-mini-app/token").header("X-DE-SSO-App-Id","external-system")
                .contentType("application/json").content("{\"mobile\":\"13800138001\",\"timestamp\":\"1796630400000\",\"nonce\":\"1234567890abcdef\",\"sign\":\"example\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.token").value("jwt"))
                .andExpect(jsonPath("$.data.exp").value(1796630400000L));
        mvc.perform(post("/tpa/wechat-mini-app/exchange").contentType("application/json").content("{\"ticket\":\"ticket\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.redirectUrl").value("/preview"));
        mvc.perform(post("/tpa/wechat-mini-app/exchange").header("X-DE-Error-Contract","2").contentType("application/json").content("{\"ticket\":\"bad\"}"))
                .andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/tpa/wechat-mini-app/token")).andExpect(status().isMethodNotAllowed());
    }

    @Test void simpleUrlNeedsOnlyThreeFieldsAndNoAppHeader() throws Exception {
        var service=mock(ExternalLoginService.class);
        var body=new ExternalLoginService.SignedRequest("13800138001","1796630400000",null,"example",null);
        when(service.url(isNull(),eq(body),any()))
                .thenReturn(new ExternalLoginService.UrlResult("https://bi.example.com/#/authorization?ticket=example",60));
        var mvc=MockMvcBuilders.standaloneSetup(new ExternalLoginServer(service))
                .setControllerAdvice(new GlobalExceptionHandler(),new ResultResponseBodyAdvice()).build();
        mvc.perform(post("/tpa/wechat-mini-app/url").contentType("application/json")
                .content("{\"mobile\":\"13800138001\",\"timestamp\":\"1796630400000\",\"sign\":\"example\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.url").value("https://bi.example.com/#/authorization?ticket=example"))
                .andExpect(jsonPath("$.data.expiresIn").value(60));
        verify(service).url(isNull(),eq(body),any());
    }

    @Test void onlyTheThreeExactRoutesArePublic() {
        Object old=ReflectionTestUtils.getField(WhitelistUtils.class,"contextPath");
        try {
            ReflectionTestUtils.setField(WhitelistUtils.class,"contextPath","/bi");
            for(String action:new String[]{"token","url","exchange"})
                assertTrue(WhitelistUtils.match("/bi/de2api/tpa/wechat-mini-app/"+action));
            assertFalse(WhitelistUtils.match("/bi/de2api/tpa/wechat-mini-app/other"));
            assertFalse(WhitelistUtils.match("/bi/de2api/tpa/wechat-mini-app/token/extra"));
            assertFalse(WhitelistUtils.match("/bi/de2api/user/info"));
        }finally{ReflectionTestUtils.setField(WhitelistUtils.class,"contextPath",old);}
    }
}
