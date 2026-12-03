package io.dataease.standalone;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class StandaloneReadinessTest {
    @Test
    void beforeStartupProbeIsUnavailableAndDoesNotAccessDatabase() throws Exception {
        DataSource source = mock(DataSource.class);
        StandaloneReadiness readiness = new StandaloneReadiness(source);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", StandaloneReadiness.HEALTH_PATH);
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        readiness.doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        verifyNoInteractions(source, chain);
    }

    @Test
    void remoteRequestCannotProbeDatabaseAndOtherRoutesPassThrough() throws Exception {
        DataSource source = mock(DataSource.class);
        StandaloneReadiness readiness = new StandaloneReadiness(source);
        MockHttpServletRequest remote = new MockHttpServletRequest("GET", StandaloneReadiness.HEALTH_PATH);
        remote.setRemoteAddr("192.0.2.12");
        remote.setLocalAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        readiness.doFilter(remote, response, chain);
        assertThat(response.getStatus()).isEqualTo(404);
        verifyNoInteractions(source, chain);
        MockHttpServletRequest api = new MockHttpServletRequest("GET", "/de2api/dataset/list");
        readiness.doFilter(api, response, chain);
        verify(chain).doFilter(api, response);
    }

    @Test
    void databaseProbeClosesConnectionAndReportsOutage() throws Exception {
        DataSource source = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(source.getConnection()).thenReturn(connection).thenThrow(new SQLException("offline"));
        when(connection.isValid(2)).thenReturn(true);
        StandaloneReadiness readiness = new StandaloneReadiness(source);
        assertThat(readiness.databaseReady()).isTrue();
        verify(connection).close();
        assertThat(readiness.databaseReady()).isFalse();
    }
}
