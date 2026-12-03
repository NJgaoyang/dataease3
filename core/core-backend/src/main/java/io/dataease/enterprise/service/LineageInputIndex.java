package io.dataease.enterprise.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Persistent parse index. Callers must read the current input and authorize
 * its dataset and datasource before using this service. This is never an ACL cache.
 */
@Service
public class LineageInputIndex {
    private static final String PARSER_VERSION="table-refs-v5";
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public LineageInputIndex(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}

    public List<String> references(long datasetId,long inputId,String sql)throws Exception{
        if(sql==null||sql.isBlank()||sql.length()>200000)
            throw new IllegalArgumentException("SQL unavailable");
        String fingerprint=fingerprint(sql);
        List<String> rows=jdbc.query("""
                SELECT references_json FROM core_lineage_input_index
                WHERE input_id=? AND dataset_id=? AND metadata_digest=?
                """,(r,i)->r.getString(1),inputId,datasetId,fingerprint);
        if(!rows.isEmpty()){
            try{
                var decoded=json.readValue(rows.getFirst(),new TypeReference<List<String>>(){});
                if(decoded!=null&&decoded.size()<=1000&&decoded.stream().allMatch(v->v!=null&&!v.isBlank()&&v.length()<=512))
                    return List.copyOf(decoded);
            }catch(com.fasterxml.jackson.core.JsonProcessingException ignored){
                // Rebuild damaged derived data from the source metadata.
            }
        }
        List<String> references=LineageService.sqlTables(sql);
        // Extremely large results can be consumed by the existing bounded UI,
        // but are not stored as unbounded derived metadata.
        if(references.size()<=1000&&references.stream().allMatch(v->v!=null&&!v.isBlank()&&v.length()<=512)){
            jdbc.update("""
                    INSERT INTO core_lineage_input_index(input_id,dataset_id,metadata_digest,references_json,updated_at)
                    VALUES(?,?,?,?,?)
                    ON DUPLICATE KEY UPDATE dataset_id=VALUES(dataset_id),
                    metadata_digest=VALUES(metadata_digest),references_json=VALUES(references_json),
                    updated_at=VALUES(updated_at)
                    """,inputId,datasetId,fingerprint,json.writeValueAsString(references),System.currentTimeMillis());
        }
        return references;
    }

    public void invalidateDataset(Long datasetId){
        if(datasetId!=null){
            jdbc.update("DELETE FROM core_lineage_input_index WHERE dataset_id=?",datasetId);
            jdbc.update("DELETE FROM core_lineage_projection_index WHERE dataset_id=?",datasetId);
            jdbc.update("DELETE FROM core_lineage_graph_index WHERE dataset_id=?",datasetId);
        }
    }

    static String fingerprint(String sql)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        digest.update(PARSER_VERSION.getBytes(StandardCharsets.UTF_8));
        digest.update((byte)0);
        return HexFormat.of().formatHex(digest.digest(sql.getBytes(StandardCharsets.UTF_8)));
    }
}
