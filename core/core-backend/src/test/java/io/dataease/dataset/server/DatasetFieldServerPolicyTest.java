package io.dataease.dataset.server;

import io.dataease.api.dataset.dto.MultFieldValuesRequest;
import io.dataease.dataset.manage.DatasetDataManage;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasetFieldServerPolicyTest {
    @Test
    void bothEnumerationEndpointsRecheckBeforeReturningValues() throws Exception {
        for (boolean filtered : List.of(true, false)) {
            var server = new DatasetFieldServer();
            var data = mock(DatasetDataManage.class);
            var guard = mock(QueryPolicyGuard.class);
            var snapshot = new QueryPolicyGuard.Snapshot(7L, null, null);
            var request = new MultFieldValuesRequest();
            ReflectionTestUtils.setField(server, "datasetDataManage", data);
            ReflectionTestUtils.setField(server, "queryPolicy", guard);
            when(guard.capture()).thenReturn(snapshot);
            when(data.getFieldEnum(request, filtered)).thenReturn(List.of("restricted"));
            var stale = DEException.of(ErrorCategory.CONFLICT, "i18n_error_version_conflict");
            doThrow(stale).when(guard).requireCurrent(snapshot);
            assertSame(stale, assertThrows(DEException.class, () -> {
                if (filtered) server.multFieldValuesForPermissions(request);
                else server.multFieldValues(request);
            }));
            var order = inOrder(guard, data);
            order.verify(guard).capture();
            order.verify(data).getFieldEnum(request, filtered);
            order.verify(guard).requireCurrent(snapshot);
        }
    }
}
