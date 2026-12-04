package io.dataease.enterprise.web;

import io.dataease.enterprise.service.LineageService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/community/lineage")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class LineageServer {
    @jakarta.annotation.Resource
    private io.dataease.enterprise.security.QueryPolicyGuard queryPolicy;
    private final LineageService lineage;
    private final io.dataease.enterprise.service.StarRocksViewLineageService views;
    public LineageServer(LineageService lineage, io.dataease.enterprise.service.StarRocksViewLineageService views){this.lineage=lineage;this.views=views;}
    private <T> T checked(java.util.function.Supplier<T> query){
        var snapshot=queryPolicy.capture();
        T result=query.get();
        queryPolicy.requireCurrent(snapshot);
        return result;
    }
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
