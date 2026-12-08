package io.dataease.datasource.server;

import io.dataease.api.ds.vo.BusiDsRequest;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class RetiredSyncImportTest {
    @Test void obsoleteSynchronizationImportFailsClosed() {
        var server = new DatasourceServer();
        var error = assertThrows(DEException.class,
                () -> ReflectionTestUtils.invokeMethod(server, "syncImportRequest", new BusiDsRequest()));
        assertEquals(ErrorCategory.FORBIDDEN, error.getCategory());
    }
}
