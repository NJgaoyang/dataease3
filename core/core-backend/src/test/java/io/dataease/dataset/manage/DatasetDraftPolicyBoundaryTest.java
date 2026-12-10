package io.dataease.dataset.manage;

import io.dataease.api.dataset.union.DatasetGroupInfoDTO;
import io.dataease.api.permissions.dataset.dto.DataSetRowPermissionsTreeDTO;
import io.dataease.exception.DEException;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DatasetDraftPolicyBoundaryTest extends io.dataease.testutil.MessageSourceTestSupport {
    private final DatasetDataManage manager = new DatasetDataManage();
    private final DatasetQueryManage queries = mock(DatasetQueryManage.class);
    private final PermissionManage policies = mock(PermissionManage.class);

    @BeforeEach void setup() throws Exception {
        ReflectionTestUtils.setField(manager, "datasetQueryManage", queries);
        ReflectionTestUtils.setField(manager, "permissionManage", policies);
        var stored = new DatasetGroupInfoDTO();
        var field = new DatasetTableFieldDTO();
        field.setId(11L);
        stored.setAllFields(List.of(field));
        when(queries.getForCount(9L)).thenReturn(stored);
        when(policies.filterColumnPermissions(anyList(), anyMap(), eq(9L), isNull()))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test void rowRestrictedDraftIsDenied() {
        when(policies.getRowPermissionsTree(9L, null))
                .thenReturn(List.of(new DataSetRowPermissionsTreeDTO()));
        assertThrows(DEException.class, () -> manager.requireUnrestrictedDraft(9L));
    }

    @Test void hiddenColumnDraftIsDenied() {
        when(policies.filterColumnPermissions(anyList(), anyMap(), eq(9L), isNull()))
                .thenReturn(List.of());
        assertThrows(DEException.class, () -> manager.requireUnrestrictedDraft(9L));
    }

    @Test void maskedColumnDraftIsDenied() {
        when(policies.filterColumnPermissions(anyList(), anyMap(), eq(9L), isNull()))
                .thenAnswer(invocation -> {
                    java.util.Map<String, io.dataease.extensions.view.dto.ColumnPermissionItem> masks =
                            invocation.getArgument(1);
                    masks.put("protected", new io.dataease.extensions.view.dto.ColumnPermissionItem());
                    return invocation.getArgument(0);
                });
        assertThrows(DEException.class, () -> manager.requireUnrestrictedDraft(9L));
    }

    @Test void unrestrictedDraftIsAllowed() {
        when(policies.getRowPermissionsTree(9L, null)).thenReturn(List.of());
        assertDoesNotThrow(() -> manager.requireUnrestrictedDraft(9L));
    }

    @Test void administratorBypassDoesNotReadPolicyFields() {
        when(policies.bypassesDataRestrictions(9L, null)).thenReturn(true);
        assertDoesNotThrow(() -> manager.requireUnrestrictedDraft(9L));
        verifyNoInteractions(queries);
    }
}
