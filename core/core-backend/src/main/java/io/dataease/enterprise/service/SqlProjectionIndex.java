package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Persistent, rebuildable projection index. Authorization and input ownership must
 * be checked by the caller on every read. Live schema is rechecked on a cache hit.
 */
@Service
public class SqlProjectionIndex {
    private static final String VERSION="projection-v13";
    private static final int MAX_JSON=2_000_000;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public SqlProjectionIndex(JdbcTemplate jdbc,ObjectMapper json){this.jdbc=jdbc;this.json=json;}

    record Snapshot(Map<String,List<String>> columns,List<SqlProjectionLineage.Projection> projections,
                    List<SqlProjectionLineage.Control> controls){
        Snapshot(Map<String,List<String>> columns,List<SqlProjectionLineage.Projection> projections){
            this(columns,projections,List.of());
        }
        SqlProjectionLineage.Analysis analysis(){return new SqlProjectionLineage.Analysis(projections,controls);}
    }

    List<SqlProjectionLineage.Projection> resolve(long datasetId,long inputId,long datasourceId,String sql,
                                                  SqlProjectionLineage.Columns reader)throws Exception{
        return resolve(datasetId,inputId,datasourceId,sql,"",reader);
    }

    List<SqlProjectionLineage.Projection> resolve(long datasetId,long inputId,long datasourceId,String sql,
                                                  String context,SqlProjectionLineage.Columns reader)throws Exception{
        return resolveAnalysis(datasetId,inputId,datasourceId,sql,context,reader).projections();
    }

    SqlProjectionLineage.Analysis resolveAnalysis(long datasetId,long inputId,long datasourceId,String sql,
                                                   String context,SqlProjectionLineage.Columns reader)throws Exception{
        String digest=fingerprint(sql,context);
        Map<String,List<String>> observed=new LinkedHashMap<>();
        SqlProjectionLineage.Columns checked=table->{
            if(observed.containsKey(table))return observed.get(table);
            if(observed.size()>=40||table==null||table.isBlank()||table.length()>512)
                throw new IllegalArgumentException("Invalid lineage table");
            List<String> fields=reader.columns(table);
            if(!validColumns(fields))throw new IllegalArgumentException("Unavailable or ambiguous columns");
            var copy=List.copyOf(fields);
            observed.put(table,copy);
            return copy;
        };
        var rows=jdbc.query("""
                SELECT snapshot_json FROM core_lineage_projection_index
                WHERE input_id=? AND dataset_id=? AND datasource_id=? AND sql_digest=?
                """,(r,n)->r.getString(1),inputId,datasetId,datasourceId,digest);
        if(!rows.isEmpty()){
            Snapshot saved=decode(rows.getFirst());
            if(saved!=null&&matches(saved,checked))return saved.analysis();
        }
        // If the physical schema changed, parse against the new schema. Discard
        // tables inspected only for an obsolete snapshot before persisting.
        Map<String,List<String>> used=new LinkedHashMap<>();
        var result=SqlProjectionLineage.analyze(sql,table->{
            var columns=checked.columns(table);
            used.put(table,columns);
            return columns;
        });
        var snapshot=new Snapshot(used,result.projections(),result.controls());
        if(valid(snapshot)){
            String payload=json.writeValueAsString(snapshot);
            if(payload.length()<=MAX_JSON)jdbc.update("""
                    INSERT INTO core_lineage_projection_index(input_id,dataset_id,datasource_id,sql_digest,snapshot_json,updated_at)
                    VALUES(?,?,?,?,?,?)
                    ON DUPLICATE KEY UPDATE dataset_id=VALUES(dataset_id),datasource_id=VALUES(datasource_id),
                      sql_digest=VALUES(sql_digest),snapshot_json=VALUES(snapshot_json),updated_at=VALUES(updated_at)
                    """,inputId,datasetId,datasourceId,digest,payload,System.currentTimeMillis());
        }
        return result;
    }

    private Snapshot decode(String value){
        if(value==null||value.length()>MAX_JSON)return null;
        try{
            var snapshot=json.readValue(value,Snapshot.class);
            return valid(snapshot)?snapshot:null;
        }catch(Exception e){return null;}
    }

    static boolean matches(Snapshot snapshot,SqlProjectionLineage.Columns reader)throws Exception{
        if(!valid(snapshot))return false;
        for(var entry:snapshot.columns().entrySet()){
            if(!entry.getValue().equals(reader.columns(entry.getKey())))return false;
        }
        return true;
    }

    private static boolean validColumns(List<String> fields){
        return fields!=null&&!fields.isEmpty()&&fields.size()<=1000
                &&fields.stream().allMatch(f->f!=null&&!f.isBlank()&&f.length()<=512)
                &&new HashSet<>(fields).size()==fields.size();
    }

    static boolean valid(Snapshot s){
        if(s==null||s.columns()==null||s.columns().size()>40||s.projections()==null||s.projections().size()>1000)return false;
        for(var e:s.columns().entrySet()){
            if(e.getKey()==null||e.getKey().isBlank()||e.getKey().length()>512||!validColumns(e.getValue()))return false;
        }
        int edges=0;
        for(var p:s.projections()){
            if(p==null||p.output()==null||p.output().isBlank()||p.output().length()>100000||p.origins()==null)return false;
            if(!p.complete()&&!p.origins().isEmpty())return false;
            if((edges+=p.origins().size())>5000)return false;
            for(var o:p.origins()){
                if(o==null||!s.columns().getOrDefault(o.table(),List.of()).contains(o.column()))return false;
            }
        }
        if(s.controls()==null||s.controls().size()>SqlProjectionLineage.CONTROL_KINDS.size())return false;
        Set<String> kinds=new HashSet<>();
        for(var control:s.controls()){
            if(control==null||!SqlProjectionLineage.CONTROL_KINDS.contains(control.kind())
                    ||!kinds.add(control.kind())||control.origins()==null||control.origins().size()>1000)return false;
            for(var origin:control.origins())
                if(origin==null||!s.columns().getOrDefault(origin.table(),List.of()).contains(origin.column()))return false;
        }
        return true;
    }

    static String fingerprint(String sql)throws Exception{return fingerprint(sql,"");}

    static String fingerprint(String sql,String context)throws Exception{
        if(context==null||context.length()>512)throw new IllegalArgumentException("Invalid catalog context");
        if(sql==null||sql.isBlank()||sql.length()>100000)throw new IllegalArgumentException("SQL unavailable");
        var md=MessageDigest.getInstance("SHA-256");
        md.update(VERSION.getBytes(StandardCharsets.UTF_8));
        md.update((byte)0);
        md.update(context.getBytes(StandardCharsets.UTF_8));
        md.update((byte)0);
        return HexFormat.of().formatHex(md.digest(sql.getBytes(StandardCharsets.UTF_8)));
    }
}
