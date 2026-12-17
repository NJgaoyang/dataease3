package io.dataease.enterprise.web;

import io.dataease.testutil.MessageSourceTestSupport;
import io.dataease.enterprise.service.ExternalLoginService;
import io.dataease.enterprise.security.ExternalLoginCredentials;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.exception.GlobalExceptionHandler;
import io.dataease.i18n.DeI18nMessageConfig;
import io.dataease.i18n.Translator;
import io.dataease.result.ResultCode;
import io.dataease.result.ResultResponseBodyAdvice;
import io.dataease.utils.WhitelistUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ExternalLoginServerTest extends MessageSourceTestSupport {
    private static final String URL_PATH = "/tpa/wechat-mini-app/url";
    private final ExternalLoginService service = mock(ExternalLoginService.class);
    private MockMvc mvc;

    @BeforeEach
    void setupMvc() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("i18n/core");
        messages.setFallbackToSystemLocale(false);
        new Translator().setMessageSource(messages);
        mvc = MockMvcBuilders.standaloneSetup(new ExternalLoginServer(service))
                .setLocaleResolver(new DeI18nMessageConfig().localeResolver())
                .setControllerAdvice(new GlobalExceptionHandler(), new ResultResponseBodyAdvice(),
                        new ExternalLoginUrlErrorAdvice())
                .build();
    }

    @Test void tokenAndExchangeUseNormalResponseEnvelopeAndNoStore() throws Exception {
        when(service.token(eq("external-system"),any(),any()))
                .thenReturn(new ExternalLoginService.TokenResult("jwt",1796630400000L,3600));
        when(service.exchange(eq("ticket"),any()))
                .thenReturn(new ExternalLoginService.ExchangeResult("jwt",1796630400000L,3600,"/preview"));
        when(service.exchange(eq("bad"),any())).thenThrow(ExternalLoginCredentials.denied());
        mvc.perform(post("/tpa/wechat-mini-app/token").header("X-DE-SSO-App-Id","external-system")
                .contentType("application/json").content("{\"mobile\":\"13800138001\",\"timestamp\":\"1796630400000\",\"nonce\":\"1234567890abcdef\",\"sign\":\"example\"}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.code").value(0)).andExpect(jsonPath("$.data.token").value("jwt"))
                .andExpect(jsonPath("$.data.exp").value(1796630400000L));
        mvc.perform(post("/tpa/wechat-mini-app/exchange").contentType("application/json").content("{\"ticket\":\"ticket\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.redirectUrl").value("/preview"));
        mvc.perform(post("/tpa/wechat-mini-app/exchange").header("X-DE-Error-Contract","2").contentType("application/json").content("{\"ticket\":\"bad\"}"))
                .andExpect(status().isUnauthorized()).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(jsonPath("$.code").value(20001)).andExpect(jsonPath("$.success").doesNotExist());
        mvc.perform(get("/tpa/wechat-mini-app/token")).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void simpleAndFullSignaturesReturnTheSameFlatUrlContract() throws Exception {
        var simple = new ExternalLoginService.SignedRequest("13800138001", "1796630400000", null, "example", null);
        var full = new ExternalLoginService.SignedRequest(simple.mobile(), simple.timestamp(), "1234567890abcdef",
                simple.sign(), "/index?miniProgram=1");
        var result = new ExternalLoginService.UrlResult("https://bi.example.com/bi/#/authorization?ticket=example", 60);
        when(service.url(isNull(), eq(simple), any())).thenReturn(result);
        when(service.url(eq("external-system"), eq(full), any())).thenReturn(result);
        var plain = post(URL_PATH).contentType("application/json").content("""
                {"mobile":"13800138001","timestamp":"1796630400000","sign":"example"}
                """);
        var signed = post(URL_PATH).contentType("application/json")
                .header("X-DE-SSO-App-Id", "external-system").header("X-DE-Error-Contract", "2").content("""
                {"mobile":"13800138001","timestamp":"1796630400000","sign":"example",
                 "nonce":"1234567890abcdef","redirectUrl":"/index?miniProgram=1"}
                """);
        for (var request : java.util.List.of(plain, signed)) {
            mvc.perform(request).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("Pragma", "no-cache"))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andExpect(content().json("""
                            {"success":true,"data":"https://bi.example.com/bi/#/authorization?ticket=example","message":""}
                            """, JsonCompareMode.STRICT));
        }
        verify(service).url(isNull(), eq(simple), any());
        verify(service).url(eq("external-system"), eq(full), any());
    }

    @Test
    void urlDenialsHaveNullDataWithNoCredentialOrInternalDetails() throws Exception {
        when(service.url(isNull(), any(), any())).thenThrow(ExternalLoginCredentials.denied())
                .thenThrow(DEException.of(ErrorCategory.FORBIDDEN, "private-detail").setErrorData("sensitive"))
                .thenThrow(new DEException(ResultCode.RESOURCE_NOT_EXIST.code(), "组织不存在"));
        for (int httpStatus : new int[]{401, 403, 404}) {
            var request = post(URL_PATH).contentType("application/json").content("{}");
            if (httpStatus != 401) request.header("X-DE-Error-Contract", "2");
            mvc.perform(request).andExpect(status().is(httpStatus))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().json("""
                            {"success":false,"data":null,"message":"获取报表数据失败, 权限不足"}
                            """, JsonCompareMode.STRICT));
        }
    }

    @Test
    void urlDenialFollowsTheRequestedLanguage() throws Exception {
        when(service.url(isNull(), any(), any())).thenThrow(ExternalLoginCredentials.denied());
        mvc.perform(post(URL_PATH).contentType("application/json").content("{}")
                        .header("Accept-Language", "en-US").locale(java.util.Locale.US))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Failed to retrieve report data, insufficient permissions"));
    }

    @Test
    void urlBindingAndInternalErrorsKeepTheirStatusesWithoutLeakingDetails() throws Exception {
        mvc.perform(post(URL_PATH).contentType("application/json").content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("""
                        {"success":false,"data":null,"message":"请求参数无效，请检查后重试。"}
                        """, JsonCompareMode.STRICT));
        verifyNoInteractions(service);
        when(service.url(isNull(), any(), any())).thenThrow(new IllegalStateException("private-detail"));
        mvc.perform(post(URL_PATH).contentType("application/json").content("{}"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().json("""
                        {"success":false,"data":null,"message":"操作失败，请联系管理员。"}
                        """, JsonCompareMode.STRICT));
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
