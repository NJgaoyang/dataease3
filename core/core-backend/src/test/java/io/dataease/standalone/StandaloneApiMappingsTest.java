package io.dataease.standalone;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurationSupport;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class StandaloneApiMappingsTest {
    @Configuration
    static class TestMvc extends WebMvcConfigurationSupport {
        @Override
        protected RequestMappingHandlerMapping createRequestMappingHandlerMapping() {
            return new StandaloneApiMappings.ApiMapping();
        }

        @Bean
        SampleController sampleController() {
            return new SampleController();
        }
    }

    @RestController
    static class SampleController {
        @GetMapping("/sample/{id}")
        String sample(@PathVariable("id") String id) { return id; }

        @PostMapping("/sample")
        String postSample(@RequestBody String data) { return data; }

        @GetMapping("/de2api/already")
        String already() { return "ok"; }
    }

    @Test
    void aliasesPreserveMethodsPathVariablesAndOriginalEndpoints() throws Exception {
        try (var context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.register(TestMvc.class);
            context.refresh();
            var mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/sample/123")).andExpect(status().isOk()).andExpect(content().string("123"));
            mvc.perform(get("/de2api/sample/123")).andExpect(status().isOk()).andExpect(content().string("123"));
            mvc.perform(post("/de2api/sample").contentType("text/plain").content("payload"))
                    .andExpect(status().isOk()).andExpect(content().string("payload"));
            mvc.perform(get("/de2api/already")).andExpect(status().isOk());
            mvc.perform(get("/de2api/de2api/already")).andExpect(status().isNotFound());
            mvc.perform(post("/de2api/sample/123")).andExpect(status().isMethodNotAllowed());
        }
    }
}
