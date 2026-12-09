package io.dataease.dataset.server;

import io.dataease.api.dataset.dto.MultFieldValuesRequest;
import io.dataease.api.dataset.dto.PreviewSqlDTO;
import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.dataset.manage.DatasetDataManage;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasetDataServerPolicyTest extends io.dataease.testutil.MessageSourceTestSupport {
    private final DatasetDataServer server=new DatasetDataServer();
    private final DatasetDataManage data=mock(DatasetDataManage.class);
    private final QueryPolicyGuard policy=mock(QueryPolicyGuard.class);
    private final ResourceAuthorizationService authorization=mock(ResourceAuthorizationService.class);
    private final QueryPolicyGuard.Snapshot snapshot=new QueryPolicyGuard.Snapshot(7L,null,null);

    @BeforeEach void setup(){
        ReflectionTestUtils.setField(server,"datasetDataManage",data);
        ReflectionTestUtils.setField(server,"queryPolicy",policy);
        ReflectionTestUtils.setField(server,"authorization",authorization);
        when(policy.capture()).thenReturn(snapshot);
    }
    @Test void enumerationRejectsStaleResultInsteadOfReturningNull()throws Exception{
        var request=new MultFieldValuesRequest();
        request.setFieldIds(List.of(11L,12L));
        var scopes=Set.of(21L,22L);
        when(data.getFieldEnum(request,true)).thenReturn(List.of("restricted"));
        when(data.policyDatasetIds(request.getFieldIds())).thenReturn(scopes);
        var stale=DEException.of(ErrorCategory.CONFLICT,"i18n_error_version_conflict");
        doThrow(stale).when(policy).requireCurrentScoped(snapshot,scopes);
        assertSame(stale,assertThrows(DEException.class,()->server.getFieldEnum(request)));
        var ordered=inOrder(policy,data);
        ordered.verify(policy).capture();
        ordered.verify(data).getFieldEnum(request,true);
        ordered.verify(data).policyDatasetIds(request.getFieldIds());
        ordered.verify(policy).requireCurrentScoped(snapshot,scopes);
    }
    @Test void permissionDenialIsNotSwallowed()throws Exception{
        var request=mock(MultFieldValuesRequest.class);
        var denied=DEException.of(ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        when(data.getFieldEnum(request,true)).thenThrow(denied);
        assertSame(denied,assertThrows(DEException.class,()->server.getFieldEnum(request)));
    }
    @Test void previewChecksAuthorizationBeforeQueryAndPolicyBeforeResponse()throws Exception{
        var request=mock(PreviewSqlDTO.class);
        when(request.getDatasourceId()).thenReturn(7L);
        when(data.previewSqlWithLog(request)).thenReturn(Map.of("data",List.of("result")));
        assertEquals(Map.of("data",List.of("result")),server.previewSql(request));
        var ordered=inOrder(policy,authorization,data);
        ordered.verify(policy).capture();
        ordered.verify(authorization).require(argThat(p -> p.getId().equals(7L) && p.getBusiEnum() == io.dataease.constant.BusiResourceEnum.DATASOURCE && p.getAuthEnum() == io.dataease.constant.AuthEnum.USER));
        ordered.verify(data).previewSqlWithLog(request);
        ordered.verify(policy).requireCurrent(snapshot);
    }
    @Test void countRechecksAfterQuery()throws Exception{
        var request=mock(DatasetGroupInfoDTO.class);
        when(request.getId()).thenReturn(7L);
        when(data.getDatasetCountWithWhere(7L)).thenReturn(9L);
        assertEquals(9L,server.getDatasetTotal(request));
        var ordered=inOrder(policy,data);
        ordered.verify(policy).capture();
        ordered.verify(data).getDatasetCountWithWhere(7L);
        ordered.verify(policy).requireCurrent(snapshot,7L);
    }
}
