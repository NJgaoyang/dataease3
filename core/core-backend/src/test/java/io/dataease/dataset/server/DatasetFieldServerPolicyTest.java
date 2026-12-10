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
    @Test void rawFieldMetadataRechecksAfterAuthorizationAndRead() {
        var server=new DatasetFieldServer();
        var fields=mock(io.dataease.dataset.manage.DatasetTableFieldManage.class);
        var auth=mock(io.dataease.enterprise.security.VisualizationResourceGuard.class);
        var policy=mock(QueryPolicyGuard.class);
        var snapshot=new QueryPolicyGuard.Snapshot(7,null,null);
        ReflectionTestUtils.setField(server,"datasetTableFieldManage",fields);
        ReflectionTestUtils.setField(server,"guard",auth);
        ReflectionTestUtils.setField(server,"queryPolicy",policy);
        when(policy.capture()).thenReturn(snapshot);
        when(fields.selectByDatasetGroupIds(List.of(21L))).thenReturn(java.util.Map.of());
        var stale=DEException.of(ErrorCategory.CONFLICT,"i18n_error_version_conflict");
        doThrow(stale).when(policy).requireCurrentScoped(snapshot,List.of(21L));
        assertSame(stale,assertThrows(DEException.class,()->server.listByDsIds(List.of(21L))));
        var order=inOrder(policy,auth,fields);
        order.verify(policy).capture();
        order.verify(auth).dataset(21L,io.dataease.constant.AuthEnum.MANAGE);
        order.verify(fields).selectByDatasetGroupIds(List.of(21L));
        order.verify(policy).requireCurrentScoped(snapshot,List.of(21L));
    }

    @Test void chartFieldDeletionLocksAndInvalidatesBeforeMutation() {
        var server=new DatasetFieldServer();
        var fields=mock(io.dataease.dataset.manage.DatasetTableFieldManage.class);
        var auth=mock(io.dataease.enterprise.security.VisualizationResourceGuard.class);
        var resources=mock(io.dataease.enterprise.service.ResourceAuthorizationService.class);
        var revision=mock(io.dataease.enterprise.security.DataPolicyRevision.class);
        ReflectionTestUtils.setField(server,"datasetTableFieldManage",fields);
        ReflectionTestUtils.setField(server,"guard",auth);
        ReflectionTestUtils.setField(server,"resourceAuthorization",resources);
        ReflectionTestUtils.setField(server,"dataPolicyRevision",revision);
        server.deleteByChartId(21L);
        var order=inOrder(resources,auth,revision,fields);
        order.verify(resources).lockBusinessMutation();
        order.verify(auth).editableChart(21L);
        order.verify(revision).bumpBusiness();
        order.verify(fields).deleteByChartId(21L);
        clearInvocations(resources,auth,revision,fields);
        var denied=DEException.of(ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        doThrow(denied).when(auth).editableChart(21L);
        assertSame(denied,assertThrows(DEException.class,()->server.deleteByChartId(21L)));
        verifyNoInteractions(revision,fields);
    }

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
