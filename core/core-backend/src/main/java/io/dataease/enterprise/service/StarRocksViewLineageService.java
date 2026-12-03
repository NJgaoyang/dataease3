package io.dataease.enterprise.service;

import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.datasource.server.DatasourceMetadataSource;
import io.dataease.enterprise.init.EnterpriseMenuBootstrap;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.extensions.datasource.dto.DatasourceSchemaDTO;
import io.dataease.extensions.datasource.factory.ProviderFactory;
import io.dataease.utils.BeanUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.util.*;

/** On-demand view and materialized-view dependencies from StarRocks metadata, never executes view SQL. */
@Service
public class StarRocksViewLineageService {
    private static final int MAX_OBJECTS=100;
    private static final int MAX_DEPTH=20;
    private static final int MAX_REFERENCES=100;
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(StarRocksViewLineageService.class);
    private final JdbcTemplate jdbc;
    private final ResourceAuthorizationService authorization;
    private final DatasourceMetadataSource physical;
    public StarRocksViewLineageService(JdbcTemplate jdbc,ResourceAuthorizationService authorization,DatasourceMetadataSource physical){
        this.jdbc=jdbc;this.authorization=authorization;this.physical=physical;
    }
    public record Dependency(String upstream,String downstream){}
    public record Result(String database,String root,List<Dependency> dependencies,List<String> warnings){}
    record Definition(boolean visible,String sql){}
    @FunctionalInterface interface Lookup {Definition read(String table)throws Exception;}

    public Result inspect(long datasetId,long datasourceId,String table){
        authorization.require(new BusiPerCheckDTO(EnterpriseMenuBootstrap.LINEAGE,BusiResourceEnum.MENU,AuthEnum.READ));
        authorization.require(new BusiPerCheckDTO(datasetId,BusiResourceEnum.DATASET,AuthEnum.AUTH));
        authorization.require(new BusiPerCheckDTO(datasourceId,BusiResourceEnum.DATASOURCE,AuthEnum.AUTH));
        if(datasetId<=0||datasourceId<=0||table==null||table.isBlank()||table.length()>512)
            throw DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");
        var inputs=jdbc.query("""
                SELECT id FROM core_dataset_table
                WHERE dataset_group_id=? AND datasource_id=? AND type='db' AND BINARY table_name=BINARY ?
                LIMIT 1
                """,(r,i)->r.getLong(1),datasetId,datasourceId,table);
        if(inputs.isEmpty())throw DEException.of(ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
        var source=physical.datasource(datasourceId);
        if(!"StarRocks".equalsIgnoreCase(source.getType()))return new Result("",table,List.of(),List.of("VIEW_UNSUPPORTED_SOURCE"));
        var catalog=physical.openCatalog(datasourceId);
        if(!catalog.labels().containsKey(table))return new Result("",table,List.of(),List.of("PHYSICAL_TABLE_MISSING"));
        var dto=new DatasourceSchemaDTO();
        BeanUtils.copyBean(dto,source);
        try(var holder=ProviderFactory.getProvider(source.getType()).getConnection(dto)){
            Connection conn=holder.getConnection();
            if(conn==null)throw new java.sql.SQLException("Connection unavailable");
            String database;
            try(var stmt=conn.createStatement()){
                stmt.setQueryTimeout(5);
                try(var rows=stmt.executeQuery("SELECT DATABASE()")){
                    database=rows.next()?rows.getString(1):null;
                }
            }
            if(database==null||database.isBlank())return new Result("",table,List.of(),List.of("VIEW_DATABASE_UNKNOWN"));
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
            String currentCatalog=null;
            try(var stmt=conn.createStatement()){
                stmt.setQueryTimeout(5);
                try(var rows=stmt.executeQuery("SELECT CATALOG()")){
                    if(rows.next())currentCatalog=rows.getString(1);
                }
            }catch(java.sql.SQLException olderVersion){
                LOG.debug("StarRocks catalog identity unavailable; restricting lineage to the selected database");
            }
            if(!identifier(currentCatalog))return trace(database,table,catalog.labels().keySet(),name->{
                if(System.nanoTime()>deadline)throw new java.sql.SQLTimeoutException("Metadata traversal timeout");
                return readDefinition(conn,database,name);
            });
            var root=new ObjectName(currentCatalog,database,table);
            return traceQualified(root,name->{
                if(System.nanoTime()>deadline)throw new java.sql.SQLTimeoutException("Metadata traversal timeout");
                return readQualifiedDefinition(conn,name);
            });
        }catch(Exception ex){
            LOG.debug("StarRocks view metadata unavailable for datasource {}",datasourceId,ex);
            return new Result("",table,List.of(),List.of("VIEW_METADATA_UNAVAILABLE"));
        }
    }

    private static Definition readDefinition(Connection conn,String database,String table)throws Exception{
        // Bound values only. Do not run SHOW CREATE or any SQL found in the definition.
        try(var stmt=conn.prepareStatement("""
                SELECT TABLE_SCHEMA,TABLE_NAME,VIEW_DEFINITION FROM information_schema.views
                WHERE TABLE_SCHEMA=? AND TABLE_NAME=? LIMIT 2
                """)){
            stmt.setString(1,database);stmt.setString(2,table);stmt.setQueryTimeout(5);
            try(var rows=stmt.executeQuery()){
                if(rows.next()){
                    String schema=rows.getString(1),name=rows.getString(2),sql=rows.getString(3);
                    if(!Objects.equals(schema,database)||!Objects.equals(name,table)||rows.next())
                        return new Definition(false,null);
                    return new Definition(true,sql==null?"":sql);
                }
            }
        }
        // StarRocks also exposes materialized view definitions as read-only system metadata.
        // Check them before base-table metadata: some versions report materialized views as tables.
        try(var stmt=conn.prepareStatement("""
                SELECT TABLE_SCHEMA,TABLE_NAME,MATERIALIZED_VIEW_DEFINITION
                FROM information_schema.materialized_views
                WHERE TABLE_SCHEMA=? AND TABLE_NAME=? LIMIT 2
                """)){
            stmt.setString(1,database);stmt.setString(2,table);stmt.setQueryTimeout(5);
            try(var rows=stmt.executeQuery()){
                if(rows.next()){
                    String schema=rows.getString(1),name=rows.getString(2),definition=rows.getString(3);
                    if(!Objects.equals(schema,database)||!Objects.equals(name,table)||rows.next())
                        return new Definition(false,null);
                    return new Definition(true,materializedSelect(definition));
                }
            }
        }catch(java.sql.SQLSyntaxErrorException unavailable){
            // Older servers or restricted metadata accounts cannot prove an object has no MV definition.
            return new Definition(false,null);
        }
        // Check the visible object type instead of guessing that an absent definition is a table.
        try(var stmt=conn.prepareStatement("""
                SELECT TABLE_SCHEMA,TABLE_NAME,TABLE_TYPE FROM information_schema.tables
                WHERE TABLE_SCHEMA=? AND TABLE_NAME=? LIMIT 2
                """)){
            stmt.setString(1,database);stmt.setString(2,table);stmt.setQueryTimeout(5);
            try(var rows=stmt.executeQuery()){
                if(!rows.next())return new Definition(false,null);
                String schema=rows.getString(1),name=rows.getString(2),type=rows.getString(3);
                boolean confirmed=Objects.equals(schema,database)&&Objects.equals(name,table)
                        &&("BASE TABLE".equalsIgnoreCase(type)||"TABLE".equalsIgnoreCase(type))&&!rows.next();
                return new Definition(confirmed,null);
            }
        }
    }

    static String materializedSelect(String definition){
        if(definition==null||definition.isBlank()||definition.length()>200000||definition.contains("$"))return "";
        try{
            var parsed=net.sf.jsqlparser.parser.CCJSqlParserUtil.parse(definition);
            if(parsed instanceof net.sf.jsqlparser.statement.select.Select select)return select.toString();
            if(parsed instanceof net.sf.jsqlparser.statement.create.view.CreateView view&&view.isMaterialized()&&view.getSelect()!=null)
                return view.getSelect().toString();
        }catch(Exception unsupported){
            // Do not heuristically split vendor DDL on AS; unsupported definitions remain unresolved.
        }
        return "";
    }

    static Result trace(String database,String root,Set<String> catalog,Lookup lookup){
        Set<Dependency> edges=new LinkedHashSet<>();
        Set<String> warnings=new LinkedHashSet<>(),visited=new HashSet<>(),active=new HashSet<>();
        visit(database,root,catalog,lookup,0,visited,active,edges,warnings);
        return new Result(database,root,List.copyOf(edges),List.copyOf(warnings));
    }

    private static void visit(String database,String name,Set<String> catalog,Lookup lookup,int depth,
                              Set<String> visited,Set<String> active,Set<Dependency> edges,Set<String> warnings){
        if(active.contains(name)){warnings.add("VIEW_CYCLE");return;}
        if(visited.contains(name))return;
        if(depth>MAX_DEPTH||visited.size()>=MAX_OBJECTS){warnings.add("VIEW_LIMIT");return;}
        visited.add(name);active.add(name);
        try{
            Definition definition=lookup.read(name);
            if(definition==null||!definition.visible()){warnings.add("VIEW_METADATA_UNAVAILABLE");return;}
            if(definition.sql()==null)return;
            if(definition.sql().isBlank()){warnings.add("VIEW_METADATA_UNAVAILABLE");return;}
            List<String> refs=LineageService.sqlTables(definition.sql());
            if(refs.size()>MAX_REFERENCES)warnings.add("VIEW_LIMIT");
            for(String ref:refs.stream().limit(MAX_REFERENCES).toList()){
                String local=localReference(database,ref);
                if(local==null){warnings.add("VIEW_EXTERNAL_REFERENCE");continue;}
                if(!catalog.contains(local)){warnings.add("VIEW_REFERENCE_NOT_VISIBLE");continue;}
                if(active.contains(local)){warnings.add("VIEW_CYCLE");continue;}
                if(edges.size()>=500){warnings.add("VIEW_LIMIT");break;}
                edges.add(new Dependency(local,name));
                visit(database,local,catalog,lookup,depth+1,visited,active,edges,warnings);
            }
        }catch(java.sql.SQLException ex){warnings.add("VIEW_METADATA_UNAVAILABLE");}
        catch(Exception ex){warnings.add("VIEW_DEFINITION_UNRESOLVED");}
        finally{active.remove(name);}
    }

    static String localReference(String database,String reference){
        if(reference==null)return null;
        // Only unambiguous one/two-part identifiers. Quoted names containing dots,
        // other schemas and external catalogs are not folded into this datasource.
        String part="(?:[A-Za-z0-9_]+|`[A-Za-z0-9_]+`)";
        if(!reference.matches(part+"(?:[.]"+part+")?"))return null;
        String[] pieces=reference.replace("`","").split("[.]");
        if(pieces.length==1)return pieces[0];
        return Objects.equals(database,pieces[0])?pieces[1]:null;
    }

    record ObjectName(String catalog,String database,String table) {
        String label(ObjectName root){
            if(catalog.equals(root.catalog)&&database.equals(root.database))return table;
            if(catalog.equals(root.catalog))return database+"."+table;
            return catalog+"."+database+"."+table;
        }
    }
    @FunctionalInterface interface QualifiedLookup {Definition read(ObjectName name)throws Exception;}

    static boolean identifier(String value){
        return value!=null&&value.length()<=128&&value.matches("[A-Za-z0-9_]+");
    }
    static ObjectName resolveReference(ObjectName context,String reference){
        if(reference==null)return null;
        String part="(?:[A-Za-z0-9_]+|`[A-Za-z0-9_]+`)";
        if(!reference.matches(part+"(?:[.]"+part+"){0,2}"))return null;
        String[] parts=reference.replace("`","").split("[.]");
        if(Arrays.stream(parts).anyMatch(p->!identifier(p)))return null;
        return switch(parts.length){
            case 1 -> new ObjectName(context.catalog,context.database,parts[0]);
            case 2 -> new ObjectName(context.catalog,parts[0],parts[1]);
            case 3 -> new ObjectName(parts[0],parts[1],parts[2]);
            default -> null;
        };
    }

    static Result traceQualified(ObjectName root,QualifiedLookup lookup){
        Set<Dependency> edges=new LinkedHashSet<>();
        Set<String> warnings=new LinkedHashSet<>();
        Map<ObjectName,Definition> definitions=new HashMap<>();
        Set<ObjectName> visited=new HashSet<>(),active=new HashSet<>();
        visitQualified(root,root,lookup,0,definitions,visited,active,edges,warnings);
        return new Result(root.database,root.table,List.copyOf(edges),List.copyOf(warnings));
    }
    private static Definition verifiedDefinition(ObjectName name,QualifiedLookup lookup,
                                                 Map<ObjectName,Definition> definitions,Set<String> warnings){
        if(definitions.containsKey(name))return definitions.get(name);
        if(definitions.size()>=MAX_OBJECTS){warnings.add("VIEW_LIMIT");return null;}
        Definition result;
        try{result=lookup.read(name);}
        catch(Exception ex){warnings.add("VIEW_METADATA_UNAVAILABLE");result=null;}
        definitions.put(name,result);
        return result;
    }
    private static void visitQualified(ObjectName root,ObjectName node,QualifiedLookup lookup,int depth,
                                       Map<ObjectName,Definition> definitions,Set<ObjectName> visited,
                                       Set<ObjectName> active,Set<Dependency> edges,Set<String> warnings){
        if(depth>MAX_DEPTH){warnings.add("VIEW_LIMIT");return;}
        if(!visited.add(node))return;
        active.add(node);
        try{
            var definition=verifiedDefinition(node,lookup,definitions,warnings);
            if(definition==null||!definition.visible()){warnings.add("VIEW_METADATA_UNAVAILABLE");return;}
            if(definition.sql()==null)return;
            if(definition.sql().isBlank()){warnings.add("VIEW_METADATA_UNAVAILABLE");return;}
            var refs=LineageService.sqlTables(definition.sql());
            if(refs.size()>MAX_REFERENCES)warnings.add("VIEW_LIMIT");
            for(String ref:refs.stream().limit(MAX_REFERENCES).toList()){
                var upstream=resolveReference(node,ref);
                if(upstream==null){warnings.add("VIEW_EXTERNAL_REFERENCE");continue;}
                if(active.contains(upstream)){warnings.add("VIEW_CYCLE");continue;}
                if(depth>=MAX_DEPTH||edges.size()>=500){warnings.add("VIEW_LIMIT");break;}
                var visible=verifiedDefinition(upstream,lookup,definitions,warnings);
                // Never expose a name from the SQL text unless source metadata confirms it.
                if(visible==null||!visible.visible()){warnings.add("VIEW_REFERENCE_NOT_VISIBLE");continue;}
                edges.add(new Dependency(upstream.label(root),node.label(root)));
                visitQualified(root,upstream,lookup,depth+1,definitions,visited,active,edges,warnings);
            }
        }catch(Exception ex){warnings.add("VIEW_DEFINITION_UNRESOLVED");}
        finally{active.remove(node);}
    }

    static boolean sameCatalog(String requested,String returned){
        return Objects.equals(requested,returned)||("default_catalog".equals(requested)&&"def".equals(returned));
    }
    private static Definition readQualifiedDefinition(Connection conn,ObjectName object)throws Exception{
        if(!identifier(object.catalog)||!identifier(object.database)||!identifier(object.table))
            return new Definition(false,null);
        // Only the validated catalog identifier is interpolated. Object names are bound.
        // Explicit catalog qualification does not mutate the pooled session or run view SQL.
        String schema="`"+object.catalog+"`.information_schema.";
        try(var stmt=conn.prepareStatement("SELECT TABLE_CATALOG,TABLE_SCHEMA,TABLE_NAME,VIEW_DEFINITION FROM "
                +schema+"views WHERE TABLE_SCHEMA=? AND TABLE_NAME=? LIMIT 2")){
            stmt.setString(1,object.database);stmt.setString(2,object.table);stmt.setQueryTimeout(5);
            try(var rows=stmt.executeQuery()){
                if(rows.next()){
                    boolean exact=sameCatalog(object.catalog,rows.getString(1))
                            &&Objects.equals(object.database,rows.getString(2))
                            &&Objects.equals(object.table,rows.getString(3));
                    String sql=rows.getString(4);
                    return exact&&!rows.next()?new Definition(true,sql==null?"":sql):new Definition(false,null);
                }
            }
        }
        if("default_catalog".equals(object.catalog)){
            // materialized_views is internal-only and does not expose TABLE_CATALOG.
            try(var stmt=conn.prepareStatement("SELECT TABLE_SCHEMA,TABLE_NAME,MATERIALIZED_VIEW_DEFINITION FROM "
                    +schema+"materialized_views WHERE TABLE_SCHEMA=? AND TABLE_NAME=? LIMIT 2")){
                stmt.setString(1,object.database);stmt.setString(2,object.table);stmt.setQueryTimeout(5);
                try(var rows=stmt.executeQuery()){
                    if(rows.next()){
                        boolean exact=Objects.equals(object.database,rows.getString(1))&&Objects.equals(object.table,rows.getString(2));
                        String sql=rows.getString(3);
                        return exact&&!rows.next()?new Definition(true,materializedSelect(sql)):new Definition(false,null);
                    }
                }
            }
        }
        try(var stmt=conn.prepareStatement("SELECT TABLE_CATALOG,TABLE_SCHEMA,TABLE_NAME,TABLE_TYPE FROM "
                +schema+"tables WHERE TABLE_SCHEMA=? AND TABLE_NAME=? LIMIT 2")){
            stmt.setString(1,object.database);stmt.setString(2,object.table);stmt.setQueryTimeout(5);
            try(var rows=stmt.executeQuery()){
                if(!rows.next())return new Definition(false,null);
                boolean exact=sameCatalog(object.catalog,rows.getString(1))&&Objects.equals(object.database,rows.getString(2))
                        &&Objects.equals(object.table,rows.getString(3));
                String type=rows.getString(4);
                return new Definition(exact&&!rows.next()&&("BASE TABLE".equalsIgnoreCase(type)||"TABLE".equalsIgnoreCase(type)),null);
            }
        }
    }
}
