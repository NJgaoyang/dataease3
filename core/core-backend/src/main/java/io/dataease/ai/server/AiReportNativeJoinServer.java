package io.dataease.ai.server;

import io.dataease.ai.engine.runtime.AiRuntimeManage;
import io.dataease.ai.scene.report.AiReportDetailJoinService;
import io.dataease.ai.scene.report.AiReportQueryAdmission;
import io.dataease.ai.security.identity.AiAccess;
import io.dataease.ai.support.AiErrors;
import io.dataease.dataset.manage.DatasetAuthorizedJoinQuery;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import io.dataease.enterprise.security.QueryPolicyGuard;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.BusiResourceEnum;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/ai/report/native-join")
@EnterpriseEndpointAccess(EnterpriseEndpointAccess.Mode.SESSION)
public class AiReportNativeJoinServer {
    private final DatasetAuthorizedJoinQuery joins;
    private final AiAccess access;
    private final AiRuntimeManage runtime;
    private final QueryPolicyGuard policy;
    private final AiReportQueryAdmission admission;
    private final ResourceAuthorizationService authorization;
    public AiReportNativeJoinServer(DatasetAuthorizedJoinQuery joins,AiAccess access,AiRuntimeManage runtime,
                                    QueryPolicyGuard policy,AiReportQueryAdmission admission,ResourceAuthorizationService authorization){
        this.joins=joins;this.access=access;this.runtime=runtime;this.policy=policy;this.admission=admission;this.authorization=authorization;
    }
    private static DatasetAuthorizedJoinQuery.Side side(AiReportDetailJoinService.Side side){
        if(side==null||side.fields()==null||side.fields().isEmpty()||!Objects.equals(side.key(),side.fields().getFirst()))
            throw AiErrors.error("invalid");
        try{return new DatasetAuthorizedJoinQuery.Side(Long.valueOf(side.datasetId()),side.fields().stream().map(Long::valueOf).toList(),side.filters());}
        catch(RuntimeException failure){throw AiErrors.error("invalid");}
    }
    @PostMapping
    public DatasetAuthorizedJoinQuery.Result query(@Valid @RequestBody AiReportDetailJoinService.Request input) throws Exception{
        if(input==null||!input.confirmed()||input.mode()==null||!Set.of("inner","left").contains(input.mode()))throw AiErrors.error("invalid");
        var owner=access.capture();var usage=runtime.usageRevision(owner);var snapshot=policy.capture();
        var left=side(input.left());var right=side(input.right());
        Runnable current=()->{
            if(!owner.equals(access.capture())||!usage.equals(runtime.usageRevision(owner)))throw AiErrors.error("scope_changed");
            authorization.require(new BusiPerCheckDTO(io.dataease.enterprise.init.EnterpriseMenuBootstrap.AI_REPORT,BusiResourceEnum.MENU,AuthEnum.READ));
            policy.requireCurrentScoped(snapshot,List.of(left.dataset(),right.dataset()));
        };
        try(var permit=admission.acquire(owner)){
            current.run();
            return joins.query(left,right,input.mode(),current);
        }
    }
}
