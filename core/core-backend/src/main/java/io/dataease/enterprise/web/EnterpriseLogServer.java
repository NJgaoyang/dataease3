package io.dataease.enterprise.web;

import io.dataease.api.log.LogApi;
import io.dataease.api.log.dto.LogGridRequest;
import io.dataease.api.log.vo.*;
import io.dataease.enterprise.service.AuditService;
import io.dataease.result.PageResult;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController("logServer")
@RequestMapping("/log")
public class EnterpriseLogServer implements LogApi {
    private final AuditService audit;
    private final HttpServletResponse response;
    public EnterpriseLogServer(AuditService audit,HttpServletResponse response){this.audit=audit;this.response=response;}
    @Override public PageResult<LogGridVO> pager(int page,int size,LogGridRequest request){return audit.page(page,size,request);}
    @Override public void export(LogGridRequest request){audit.writeResponse(request,response);}
    @Override public List<LogOpVO> logOptions(){return audit.options();}
    @Override public void writeExcel(String filePath,LogGridRequest request,List<Long> scope){audit.writeExcel(filePath,request,scope);}
}
