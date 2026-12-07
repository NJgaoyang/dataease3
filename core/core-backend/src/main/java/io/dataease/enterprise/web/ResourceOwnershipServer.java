package io.dataease.enterprise.web;

import io.dataease.enterprise.service.ResourceOwnershipService;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/community/resource-ownership")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class ResourceOwnershipServer {
    private final ResourceOwnershipService service;
    public ResourceOwnershipServer(ResourceOwnershipService service){this.service=service;}
    @GetMapping
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public ResourceOwnershipService.Details details(@RequestParam String type,@RequestParam Long id){
        return service.details(type,id);
    }
    @GetMapping("/candidates")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<ResourceOwnershipService.Owner> candidates(@RequestParam String type,@RequestParam Long id,
                                                            @RequestParam(defaultValue="") String keyword){
        return service.candidates(type,id,keyword);
    }
    @PostMapping("/transfer")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void transfer(@RequestBody ResourceOwnershipService.Transfer request){service.transfer(request);}
}
