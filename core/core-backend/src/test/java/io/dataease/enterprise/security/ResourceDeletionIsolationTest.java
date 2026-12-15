package io.dataease.enterprise.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.*;

class ResourceDeletionIsolationTest {
    private JdbcTemplate jdbc;
    private ResourceDeletionIsolation isolation;

    @BeforeEach
    void setup(){
        jdbc=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:deletion_"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        for(String table:java.util.List.of("data_visualization_info","snapshot_data_visualization_info")){
            jdbc.execute("CREATE TABLE "+table+"(id BIGINT PRIMARY KEY, component_data VARCHAR, canvas_style_data VARCHAR)");
            jdbc.update("INSERT INTO "+table+" VALUES (?,?,?)",41L,"[]","{}");
            jdbc.update("INSERT INTO "+table+" VALUES (?,?,?)",42L,"[]","{}");
        }
        for(String table:java.util.List.of("core_chart_view","snapshot_core_chart_view")){
            jdbc.execute("CREATE TABLE "+table+"(id BIGINT PRIMARY KEY,scene_id BIGINT,table_id BIGINT,chart_type VARCHAR,data_from VARCHAR,is_plugin BOOLEAN,copy_id BIGINT,copy_from BIGINT)");
        }
        for(String table:java.util.List.of("visualization_link_jump_info","snapshot_visualization_link_jump_info"))
            jdbc.execute("CREATE TABLE "+table+"(target_dv_id BIGINT)");
        isolation=new ResourceDeletionIsolation(jdbc);
    }

    @Test void isolatedCanvasAndNativeChartCanBeDeletedWithoutInvalidatingOtherReports(){
        assertTrue(isolation.independentCanvas(41L));
        jdbc.update("INSERT INTO core_chart_view VALUES (?,?,?,?,?,?,?,?)",51L,41L,71L,"private","dataset",false,null,null);
        assertTrue(isolation.independentCanvas(41L));
        jdbc.update("UPDATE snapshot_data_visualization_info SET component_data=? WHERE id=42","[{\"id\":\"51\"}]");
        assertFalse(isolation.independentCanvas(41L));
    }

    @Test void inboundJumpTemplateAndCopiedChartsRetainBroadProtection(){
        jdbc.update("INSERT INTO snapshot_visualization_link_jump_info VALUES (?)",41L);
        assertFalse(isolation.independentCanvas(41L));
        jdbc.update("DELETE FROM snapshot_visualization_link_jump_info");
        jdbc.update("INSERT INTO snapshot_core_chart_view VALUES (?,?,?,?,?,?,?,?)",51L,41L,71L,"private","template",false,null,null);
        assertFalse(isolation.independentCanvas(41L));
        jdbc.update("UPDATE snapshot_core_chart_view SET data_from='dataset'");
        jdbc.update("INSERT INTO core_chart_view VALUES (?,?,?,?,?,?,?,?)",52L,42L,71L,"private","dataset",false,null,51L);
        assertFalse(isolation.independentCanvas(41L));
    }

    @Test void materialAndUnknownDocumentsRetainBroadProtection(){
        jdbc.update("UPDATE data_visualization_info SET canvas_style_data=? WHERE id=41","{\"background\":\"material://21\"}");
        assertFalse(isolation.independentCanvas(41L));
        jdbc.update("UPDATE data_visualization_info SET canvas_style_data=? WHERE id=41","not-json");
        assertFalse(isolation.independentCanvas(41L));
    }

    @Test void datasetReferenceChecksIncludeDraftAiAndNativeChart(){
        assertTrue(isolation.independentDatasetOrDatasource(71L));
        jdbc.update("UPDATE snapshot_data_visualization_info SET component_data=? WHERE id=41",
                "[{\"component\":\"AiCombination\",\"propValue\":{\"operands\":[{\"operand\":{\"datasetId\":\"71\"}}]}}]");
        assertFalse(isolation.independentDatasetOrDatasource(71L));
        assertTrue(isolation.hasAiDatasetReference(71L));
        assertFalse(isolation.hasAiDatasetReference(72L));
        assertTrue(isolation.independentDatasetOrDatasource(72L));
        jdbc.update("INSERT INTO core_chart_view VALUES (?,?,?,?,?,?,?,?)",51L,41L,72L,"private","dataset",false,null,null);
        assertFalse(isolation.independentDatasetOrDatasource(72L));
    }
}
