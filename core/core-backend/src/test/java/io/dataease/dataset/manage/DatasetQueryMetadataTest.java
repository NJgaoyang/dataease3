package io.dataease.dataset.manage;

import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dao.auto.repo.CoreDatasetTableFieldRepository;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.system.manage.CoreUserManage;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasetQueryMetadataTest {
    @Test void queryIdentityDoesNotLoadDirectoryNamesOrFullFieldMetadata() {
        var repository=mock(CoreDatasetGroupRepository.class);
        var fields=mock(CoreDatasetTableFieldRepository.class);
        var users=mock(CoreUserManage.class);
        var service=new DatasetQueryManage();
        ReflectionTestUtils.setField(service,"coreDatasetGroupRepository",repository);
        ReflectionTestUtils.setField(service,"coreDatasetTableFieldRepository",fields);
        ReflectionTestUtils.setField(service,"coreUserManage",users);
        var row=new CoreDatasetGroup();
        row.setId(10L);
        row.setNodeType("dataset");
        row.setIsCross(false);
        when(repository.findById(10L)).thenReturn(Optional.of(row));
        var info=service.getQueryDatasetInfo(10L);
        assertNotNull(info);
        assertEquals(10L,info.getId());
        assertEquals(false,info.getIsCross());
        verifyNoInteractions(fields,users);
        row.setNodeType("folder");
        assertNull(service.getQueryDatasetInfo(10L));
        assertNull(service.getQueryDatasetInfo(99L));
    }
}
