package io.dataease.enterprise.web;

import io.dataease.enterprise.service.LineageService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/community/lineage")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class LineageServer {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;
    @jakarta.annotation.Resource
    private io.dataease.enterprise.service.ExcelFormulaLineageService excelFormulas;
    private final LineageService lineage;
    private final io.dataease.enterprise.service.PhysicalLineageService physical;
    private final io.dataease.enterprise.service.StarRocksViewLineageService views;
    private final io.dataease.enterprise.service.SqlFieldLineageService sqlFields;
    public LineageServer(LineageService lineage, io.dataease.enterprise.service.PhysicalLineageService physical,io.dataease.enterprise.service.StarRocksViewLineageService views,io.dataease.enterprise.service.SqlFieldLineageService sqlFields){this.lineage=lineage;this.physical=physical;this.views=views;this.sqlFields=sqlFields;}
    private <T> T checked(java.util.function.Supplier<T> query){
        var snapshot=queryPolicy.capture();
        T result=query.get();
        queryPolicy.requireCurrent(snapshot);
        return result;
    }
    @GetMapping("/excel-formulas")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public io.dataease.enterprise.service.ExcelFormulaLineageService.Result excelFormulas(
            @RequestParam long datasetId,@RequestParam long datasourceId,@RequestParam String table){
        return checked(()->excelFormulas.inspect(datasetId,datasourceId,table));
    }
    @GetMapping("/sql-columns")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public io.dataease.enterprise.service.SqlFieldLineageService.Result sqlColumns(@RequestParam long datasetId,@RequestParam long inputId){return checked(()->sqlFields.inspect(datasetId,inputId));}
    @GetMapping("/datasets")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public LineageService.Options datasets(@RequestParam(defaultValue="") String keyword,
                                            @RequestParam(required=false) String cursor){
        return checked(()->lineage.datasets(keyword,cursor));
    }
    @GetMapping("/table-impact")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public LineageService.Impact tableImpact(@RequestParam long datasourceId,
                                             @RequestParam String table,
                                             @RequestParam(required=false) String cursor){
        return checked(()->lineage.tableImpact(datasourceId,table,cursor));
    }
    @GetMapping("/physical-columns")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public io.dataease.enterprise.service.PhysicalLineageService.Result physicalColumns(
            @RequestParam long datasetId,@RequestParam long datasourceId,@RequestParam String table){
        return checked(()->physical.inspect(datasetId,datasourceId,table));
    }
    @GetMapping("/view-dependencies")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public io.dataease.enterprise.service.StarRocksViewLineageService.Result viewDependencies(
            @RequestParam long datasetId,@RequestParam long datasourceId,@RequestParam String table){
        return checked(()->views.inspect(datasetId,datasourceId,table));
    }
    @GetMapping("/datasets/{id}")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public LineageService.Graph graph(@PathVariable long id){return checked(()->lineage.dataset(id));}
}
