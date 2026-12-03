package io.dataease.enterprise.web;

import io.dataease.api.spreadsheet.SpreadsheetApi;
import io.dataease.api.spreadsheet.dto.*;
import io.dataease.api.spreadsheet.vo.*;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.service.CommunitySpreadsheetService;
import io.dataease.model.BusiNodeRequest;
import io.dataease.model.ResourceDeleteRequest;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;
import java.util.function.Supplier;

import static io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.READ;

/** Public spreadsheet API implemented independently of commercial extensions. */
@RestController
@RequestMapping("/spreadsheet")
@EnterpriseEndpointAccess
public class CommunitySpreadsheetServer implements SpreadsheetApi {
    private final CommunitySpreadsheetService service;
    private final QueryPolicyGuard queryPolicy;
    public CommunitySpreadsheetServer(CommunitySpreadsheetService service,QueryPolicyGuard queryPolicy){
        this.service=service;this.queryPolicy=queryPolicy;
    }
    private <T> T read(Supplier<T> query){
        var snapshot=queryPolicy.capture();T result=query.get();queryPolicy.requireCurrent(snapshot);return result;
    }
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO createFolder(SpreadsheetCreator request){return service.createFolder(request);}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO create(SpreadsheetEditor request){return service.create(request);}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO update(SpreadsheetEditor request){return service.update(request);}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO get(Long id){return read(()->service.get(id,false));}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO findById(SpreadsheetEditor request){return get(request==null?null:request.getId());}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO findEditById(SpreadsheetEditor request){return read(()->service.get(request==null?null:request.getId(),true));}
    @Override @EnterpriseEndpointAccess(READ) public List<SpreadsheetTreeVO> tree(BusiNodeRequest request){return read(()->service.tree(request));}
    @Override @EnterpriseEndpointAccess(READ) public void move(SpreadsheetEditor request){service.move(request);}
    @Override @EnterpriseEndpointAccess(READ) public void rename(SpreadsheetEditor request){service.rename(request);}
    @Override @EnterpriseEndpointAccess(READ) public void delete(ResourceDeleteRequest request){service.delete(request);}
    @Override @EnterpriseEndpointAccess(READ) public boolean nameCheck(SpreadsheetEditor request){return read(()->service.nameCheck(request));}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO updateStatus(SpreadsheetEditor request){return service.updateStatus(request);}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetVO recoverToPublished(SpreadsheetEditor request){return service.recover(request);}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetOuterParamsDTO getOuterParams(Long id){return read(()->service.outerParams(id,false));}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetOuterParamsDTO getOuterParamsSnapshot(Long id){return read(()->service.outerParams(id,true));}
    @Override @EnterpriseEndpointAccess(READ) public SpreadsheetOuterParamsDTO saveOuterParams(SpreadsheetOuterParamsDTO request){return service.saveOuterParams(request);}
}
