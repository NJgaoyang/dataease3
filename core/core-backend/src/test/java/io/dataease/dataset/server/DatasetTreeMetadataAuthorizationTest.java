package io.dataease.dataset.server;

import io.dataease.dataset.manage.DatasetGroupManage;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasetTreeMetadataAuthorizationTest extends io.dataease.testutil.MessageSourceTestSupport {
    @Test void metadataCannotBeLoadedForUnauthorizedDataset() {
        var server=new DatasetTreeServer();
        var auth=mock(ResourceAuthorizationService.class);
        var data=mock(DatasetGroupManage.class);
        var policy=mock(io.dataease.enterprise.security.QueryPolicyGuard.class);
        ReflectionTestUtils.setField(server,"queryPolicy",policy);
        ReflectionTestUtils.setField(server,"resourceAuthorization",auth);
        ReflectionTestUtils.setField(server,"datasetGroupManage",data);
        var denied=DEException.of(ErrorCategory.FORBIDDEN,"i18n_error_forbidden");
        doThrow(denied).when(auth).require(any());
        assertSame(denied,assertThrows(DEException.class,()->server.detailWithPerm(List.of(9L))));
        assertSame(denied,assertThrows(DEException.class,()->server.panelGetDsDetails(List.of(9L))));
        assertSame(denied,assertThrows(DEException.class,()->server.details(9L)));
        assertSame(denied,assertThrows(DEException.class,()->server.getSqlParams(List.of(9L))));
        verifyNoInteractions(data);
    }

    @Test void metadataScopeIsCapturedBeforeAuthorizationAndRecheckedAfterReading() throws Exception {
        var server=new DatasetTreeServer();
        var auth=mock(ResourceAuthorizationService.class);
        var data=mock(DatasetGroupManage.class);
        var policy=mock(io.dataease.enterprise.security.QueryPolicyGuard.class);
        var snapshot=new io.dataease.enterprise.security.QueryPolicyGuard.Snapshot(7,null,null);
        ReflectionTestUtils.setField(server,"resourceAuthorization",auth);
        ReflectionTestUtils.setField(server,"datasetGroupManage",data);
        ReflectionTestUtils.setField(server,"queryPolicy",policy);
        when(policy.capture()).thenReturn(snapshot);
        var ids=List.of(9L);
        var stale=DEException.of(ErrorCategory.CONFLICT,"i18n_error_version_conflict");
        doThrow(stale).when(policy).requireCurrentScoped(snapshot,ids);
        assertSame(stale,assertThrows(DEException.class,()->server.panelGetDsDetails(ids)));
        var order=inOrder(policy,auth,data);
        order.verify(policy).capture();
        order.verify(auth).require(any());
        order.verify(data).getDetail(ids);
        order.verify(policy).requireCurrentScoped(snapshot,ids);
    }

    @Test void virtualOrganizationRootCannotBeSavedOrMoved(){
        var server=new DatasetTreeServer();
        var request=new io.dataease.api.dataset.union.DatasetGroupInfoDTO();
        request.setId(9L);
        request.setPid(0L);
        request.setOrgRoot(true);
        assertThrows(DEException.class,()->server.save(request));
        assertThrows(DEException.class,()->server.move(request));
    }

    @Test void createCannotOverwriteExistingDatasetId(){
        var server=new DatasetTreeServer();
        var request=new io.dataease.api.dataset.union.DatasetGroupInfoDTO();
        request.setId(9L);
        assertThrows(DEException.class,()->server.create(request));
    }
}
