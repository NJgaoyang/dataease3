package io.dataease.datasource.manage;

import io.dataease.api.dataset.vo.DataSQLBotAssistantVO;
import io.dataease.dao.auto.entity.CoreDatasource;
import io.dataease.dao.auto.interceptor.EncryptDecryptConverter;
import io.dataease.dataset.manage.DatasetSQLBotManage;
import io.dataease.datasource.dao.auto.entity.CoreDeEngine;
import io.dataease.datasource.dao.auto.repository.CoreDatasourceRepository;
import io.dataease.datasource.provider.CalciteProvider;
import io.dataease.datasource.provider.ExcelUtils;
import io.dataease.utils.CommonThreadPool;
import io.dataease.utils.EncryptUtils;
import io.dataease.utils.LogUtil;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasourceDecryptionTest {
    private static final String JSON = "{\"dataBase\":\"sample\"}";
    private static final String SHEETS = """
            [{"tableName":"Sales","deTableName":"sheet_1","fileName":"sales.xlsx"}]
            """;

    @Test
    void entityAndProjectionReadsApplyTheJpaConverterOnce() {
        var config = new Configuration()
                .addAnnotatedClass(CoreDatasource.class)
                .addAnnotatedClass(CoreDeEngine.class)
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL")
                .setProperty("hibernate.hbm2ddl.auto", "create-drop");
        try (var crypto = mockStatic(EncryptUtils.class);
             var factory = config.buildSessionFactory();
             var session = factory.openSession()) {
            crypto.when(() -> EncryptUtils.aesDecrypt("stored")).thenReturn(JSON);
            var tx = session.beginTransaction();
            session.createNativeMutationQuery("""
                    insert into core_datasource(id, name, type, configuration, create_time, update_time)
                    values(1, 'sample', 'StarRocks', 'stored', 1, 1)
                    """).executeUpdate();
            session.createNativeMutationQuery("""
                    insert into core_de_engine(id, type, configuration) values(-1, 'mysql', 'stored')
                    """).executeUpdate();
            var source = session.find(CoreDatasource.class, 1L);
            assertEquals(JSON, source.getConfiguration());
            assertEquals(JSON, session.find(CoreDeEngine.class, -1L).getConfiguration());
            assertEquals(JSON, session.createQuery("select d.configuration from CoreDatasource d", String.class)
                    .getSingleResult());
            crypto.verify(() -> EncryptUtils.aesDecrypt("stored"), times(3));
            tx.rollback();
        }
    }

    @Test
    void failedConversionStillWarnsWithoutLoggingTheStoredValue() {
        var converter = new EncryptDecryptConverter();
        try (var log = mockStatic(LogUtil.class)) {
            assertNull(converter.convertToEntityAttribute(null));
            log.verifyNoInteractions();
            String invalid = "bad!";
            assertEquals(invalid, converter.convertToEntityAttribute(invalid));
            log.verify(() -> LogUtil.warn(argThat((String message) -> !message.contains(invalid))));
        }
    }

    @Test
    void chartReadsCopyConvertedConfigurationsWithoutDecryptingAgain() {
        var repository = mock(CoreDatasourceRepository.class);
        var engine = mock(EngineConfigManage.class);
        var manage = new DataSourceManage(null);
        ReflectionTestUtils.setField(manage, "coreDatasourceRepository", repository);
        ReflectionTestUtils.setField(manage, "engineConfigManage", engine);
        var source = new CoreDatasource();
        source.setConfiguration(JSON);
        when(repository.findById(1L)).thenReturn(Optional.of(source));
        when(engine.getDeEngine()).thenReturn(source);
        try (var crypto = mockStatic(EncryptUtils.class)) {
            assertNull(manage.getCoreDatasource(null));
            assertNull(manage.getCoreDatasource(2L));
            for (long id : List.of(1L, -1L)) {
                var copy = manage.getCoreDatasource(id);
                assertNotSame(source, copy);
                assertEquals(JSON, copy.getConfiguration());
                copy.setConfiguration("changed");
                assertEquals(JSON, source.getConfiguration());
            }
            crypto.verifyNoInteractions();
        }
    }

    @Test
    void startupLeavesManagedDatasourceUntouched() {
        var source = new CoreDatasource();
        source.setId(1L);
        source.setType("StarRocks");
        source.setConfiguration(JSON);
        var repository = mock(CoreDatasourceRepository.class);
        when(repository.findAll()).thenReturn(List.of(source));
        var tasks = mock(CommonThreadPool.class);
        var provider = spy(new CalciteProvider());
        doReturn(null).when(provider).take();
        ReflectionTestUtils.setField(provider, "coreDatasourceRepository", repository);
        ReflectionTestUtils.setField(provider, "engineConfigManage", mock(EngineConfigManage.class));
        ReflectionTestUtils.setField(provider, "commonThreadPool", tasks);
        try (var crypto = mockStatic(EncryptUtils.class)) {
            provider.initConnectionPool();
            verify(tasks).addTask(any(Runnable.class));
            assertEquals(JSON, source.getConfiguration());
            crypto.verifyNoInteractions();
        }
    }

    @Test
    void excelAcceptsConvertedSheetsAndLegacyEncryptedImports() {
        var source = new CoreDatasource();
        source.setType("Excel");
        source.setConfiguration(SHEETS);
        var expected = Map.of("Sales", "sheet_1");
        try (var crypto = mockStatic(EncryptUtils.class)) {
            assertEquals("sales.xlsx", ExcelUtils.getFileName(source));
            assertEquals(expected, ExcelUtils.getTableNamesMap("Excel", "  " + SHEETS));
            assertEquals(expected, ExcelUtils.getTableNamesMap("ExcelRemote", "{\"sheets\":" + SHEETS + "}"));
            assertEquals(expected, ExcelUtils.getTableNamesMap("ExcelRemote", SHEETS));
            crypto.verifyNoInteractions();
            crypto.when(() -> EncryptUtils.aesDecrypt("legacy")).thenReturn(SHEETS);
            assertEquals(expected, ExcelUtils.getTableNamesMap("Excel", "legacy"));
            crypto.verify(() -> EncryptUtils.aesDecrypt("legacy"));
        }
    }

    @Test
    void sqlBotUsesConvertedProjectionAndEngineButStillDecodesExternalCiphertext() {
        var manage = new DatasetSQLBotManage();
        ReflectionTestUtils.setField(manage, "environment", new MockEnvironment());
        var engine = new CoreDatasource();
        engine.setType("mysql");
        engine.setConfiguration(JSON);
        ReflectionTestUtils.setField(manage, "deEngine", engine);
        var row = new HashMap<String, Object>(Map.of("cd_id", 1L, "cd_type", "StarRocks",
                "cd_name", "test", "cd_configuration", JSON));
        try (var crypto = mockStatic(EncryptUtils.class)) {
            DataSQLBotAssistantVO result = ReflectionTestUtils.invokeMethod(manage, "buildDs", row, false);
            assertEquals("sample", result.getDataBase());
            row.put("cd_type", "Excel");
            result = ReflectionTestUtils.invokeMethod(manage, "buildDs", row, false);
            assertEquals("sample", result.getDataBase());
            crypto.verifyNoInteractions();
            row.put("cd_type", "StarRocks");
            row.put("cd_configuration", "stored");
            crypto.when(() -> EncryptUtils.aesDecrypt("stored")).thenReturn(JSON);
            result = ReflectionTestUtils.invokeMethod(manage, "buildDs", row, true);
            assertEquals("sample", result.getDataBase());
            crypto.verify(() -> EncryptUtils.aesDecrypt("stored"));
        }
    }
}
