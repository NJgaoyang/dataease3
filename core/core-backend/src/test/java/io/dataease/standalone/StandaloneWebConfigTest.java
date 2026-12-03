package io.dataease.standalone;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;

import java.nio.file.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class StandaloneWebConfigTest {
    private String originalHome;
    private Path home;

    @BeforeEach
    void setUp() throws Exception {
        originalHome=System.getProperty("dataease.home");
        home=Files.createTempDirectory("dataease-web-test");
        Files.createDirectories(home.resolve("web"));
        Files.writeString(home.resolve("web/index.html"),"<html>ok</html>");
        System.setProperty("dataease.home",home.toString());
    }

    @AfterEach
    void tearDown() throws Exception {
        if(originalHome==null)System.clearProperty("dataease.home");else System.setProperty("dataease.home",originalHome);
        if(home!=null)try(var stream=Files.walk(home)){stream.sorted(java.util.Comparator.reverseOrder()).forEach(p->{try{Files.deleteIfExists(p);}catch(Exception ignored){}});}
    }

    @Test
    void browserHistoryNavigationRedirectsToHashButApiDoesNot() throws Exception {
        StandaloneWebConfig.SpaHistoryFallbackFilter filter=new StandaloneWebConfig.SpaHistoryFallbackFilter();

        MockHttpServletRequest page=new MockHttpServletRequest("GET","/dashboard/123");
        page.addHeader("Accept","text/html,application/xhtml+xml");
        MockHttpServletResponse pageResponse=new MockHttpServletResponse();
        FilterChain pageChain=mock(FilterChain.class);
        filter.doFilter(page,pageResponse,pageChain);
        verify(pageChain,never()).doFilter(any(),any());
        assertThat(pageResponse.getRedirectedUrl()).isEqualTo("/#/dashboard/123");

        MockHttpServletRequest api=new MockHttpServletRequest("GET","/de2api/dataset/query");
        api.addHeader("Accept","text/html,application/xhtml+xml");
        MockHttpServletResponse apiResponse=new MockHttpServletResponse();
        FilterChain apiChain=mock(FilterChain.class);
        filter.doFilter(api,apiResponse,apiChain);
        verify(apiChain).doFilter(api,apiResponse);
        assertThat(apiResponse.getRedirectedUrl()).isNull();
    }
}
