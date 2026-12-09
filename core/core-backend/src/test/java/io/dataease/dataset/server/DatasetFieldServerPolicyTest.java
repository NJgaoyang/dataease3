package io.dataease.dataset.server;

import io.dataease.api.dataset.dto.MultFieldValuesRequest;
import io.dataease.dataset.manage.DatasetDataManage;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasetFieldServerPolicyTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test
    void bothEnumerationEndpointsRecheckBeforeReturningValues() throws Exception {
        for (boolean filtered : List.of(true, false)) {
            var server = new DatasetFieldServer();
            var data = mock(DatasetDataManage.class);
            var guard = mock(QueryPolicyGuard.class);
            var snapshot = new QueryPolicyGuard.Snapshot(7L, null, null);
            var request = new MultFieldValuesRequest();
            request.setFieldIds(List.of(11L, 12L));
            var scopes = Set.of(21L, 22L);
            ReflectionTestUtils.setField(server, "datasetDataManage", data);
            ReflectionTestUtils.setField(server, "queryPolicy", guard);
            when(guard.capture()).thenReturn(snapshot);
            when(data.getFieldEnum(request, filtered)).thenReturn(List.of("restricted"));
            when(data.policyDatasetIds(request.getFieldIds())).thenReturn(scopes);
            var stale = DEException.of(ErrorCategory.CONFLICT, "i18n_error_version_conflict");
            doThrow(stale).when(guard).requireCurrentScoped(snapshot, scopes);
            assertSame(stale, assertThrows(DEException.class, () -> {
                if (filtered) server.multFieldValuesForPermissions(request);
                else server.multFieldValues(request);
            }));
            var order = inOrder(guard, data);
            order.verify(guard).capture();
            order.verify(data).getFieldEnum(request, filtered);
            order.verify(data).policyDatasetIds(request.getFieldIds());
            order.verify(guard).requireCurrentScoped(snapshot, scopes);
        }
    }
}
