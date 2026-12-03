package io.dataease.enterprise.service;

import io.dataease.api.log.dto.LogGridRequest;
import io.dataease.api.log.vo.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.result.PageResult;
import org.apache.commons.lang3.StringUtils;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.file.*;
import java.util.*;

@Service
public class AuditService {
    private final AuditLogRepository logs;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final EnterpriseAccessService access;

    public AuditService(AuditLogRepository logs,UserRepository users,OrganizationRepository organizations,EnterpriseAccessService access){
        this.logs=logs;this.users=users;this.organizations=organizations;this.access=access;
    }

    public PageResult<LogGridVO> page(int page,int size,LogGridRequest request){
        List<AuditLogEntity> allowed=filtered(request);
        int p=Math.max(1,page),s=Math.max(1,Math.min(500,size)),from=Math.min((p-1)*s,allowed.size()),to=Math.min(from+s,allowed.size());
        List<LogGridVO> content=allowed.subList(from,to).stream().map(this::toVo).toList();
        return new PageResult<>(content,(long)allowed.size(),PageRequest.of(p-1,s));
    }

    public List<LogOpVO> options(){
        return List.of(new LogOpVO("READ","读取",List.of()),new LogOpVO("WRITE","写入",List.of()),
                new LogOpVO("EXPORT","导出",List.of()),new LogOpVO("LOGIN","认证",List.of()));
    }

    public void writeExcel(String filePath,LogGridRequest request,List<Long> scope){
        List<AuditLogEntity> rows=filtered(request);
        if(scope!=null&&!scope.isEmpty())rows=rows.stream().filter(r->r.getOrganizationId()!=null&&scope.contains(r.getOrganizationId())).toList();
        Path path=Paths.get(filePath).toAbsolutePath().normalize();
        try{
            Files.createDirectories(path.getParent());
            try(Workbook wb=new XSSFWorkbook()){
                Sheet sheet=wb.createSheet("操作日志");Row header=sheet.createRow(0);
                String[] heads={"操作","详情","用户","IP","时间","结果"};
                for(int i=0;i<heads.length;i++)header.createCell(i).setCellValue(heads[i]);
                int rowIndex=1;
                for(AuditLogEntity entity:rows){
                    LogGridVO vo=toVo(entity);Row row=sheet.createRow(rowIndex++);
                    row.createCell(0).setCellValue(vo.getOpText());row.createCell(1).setCellValue(vo.getOpDetail());
                    row.createCell(2).setCellValue(vo.getName());row.createCell(3).setCellValue(vo.getIp());
                    row.createCell(4).setCellValue(vo.getTime());row.createCell(5).setCellValue(vo.isSuccess()?"成功":"失败");
                }
                try(OutputStream out=Files.newOutputStream(path,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING)){wb.write(out);}
            }
        }catch(IOException e){throw new IllegalStateException("无法导出审计日志",e);}
    }

    public void writeResponse(LogGridRequest request,jakarta.servlet.http.HttpServletResponse response){
        try(Workbook wb=new XSSFWorkbook()){
            Sheet sheet=wb.createSheet("操作日志");String[] heads={"操作","详情","用户","IP","时间","结果"};Row h=sheet.createRow(0);for(int i=0;i<heads.length;i++)h.createCell(i).setCellValue(heads[i]);
            int n=1;for(AuditLogEntity entity:filtered(request)){LogGridVO vo=toVo(entity);Row r=sheet.createRow(n++);r.createCell(0).setCellValue(vo.getOpText());r.createCell(1).setCellValue(vo.getOpDetail());r.createCell(2).setCellValue(vo.getName());r.createCell(3).setCellValue(vo.getIp());r.createCell(4).setCellValue(vo.getTime());r.createCell(5).setCellValue(vo.isSuccess()?"成功":"失败");}
            response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");response.setHeader("Content-Disposition","attachment; filename=audit-log.xlsx");wb.write(response.getOutputStream());response.flushBuffer();
        }catch(IOException e){throw new IllegalStateException("无法导出审计日志",e);}
    }

    private List<AuditLogEntity> filtered(LogGridRequest request){
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        if(!actor.systemAdmin()&&!actor.organizationAdmin())throw access.forbidden();
        Set<Long> allowedOrgs=null;
        if(!actor.systemAdmin()){allowedOrgs=new HashSet<>();for(OrganizationEntity o:accessOrganizations())allowedOrgs.add(o.getId());}
        final Set<Long> scope=allowedOrgs;
        String keyword=request==null?null:request.getKeyword();
        List<AuditLogEntity> result=logs.findAll(Sort.by(Sort.Direction.DESC,"createdAt")).stream()
                .filter(l->scope==null||l.getOrganizationId()!=null&&scope.contains(l.getOrganizationId()))
                .filter(l->request==null||request.getUid()==null||request.getUid().isEmpty()||request.getUid().contains(l.getUserId()))
                .filter(l->request==null||request.getOid()==null||request.getOid().isEmpty()||request.getOid().contains(l.getOrganizationId()))
                .filter(l->request==null||request.getTime()==null||request.getTime().size()<2||l.getCreatedAt()>=request.getTime().get(0)&&l.getCreatedAt()<=request.getTime().get(1))
                .filter(l->request==null||request.getOp()==null||request.getOp().isEmpty()||request.getOp().contains(category(l)))
                .filter(l->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(l.getPath(),keyword)||users.findById(l.getUserId()==null?-1L:l.getUserId()).map(u->StringUtils.containsIgnoreCase(u.getName(),keyword)||StringUtils.containsIgnoreCase(u.getAccount(),keyword)).orElse(false))
                .toList();
        if(request!=null&&Boolean.FALSE.equals(request.getTimeDesc())){result=new ArrayList<>(result);Collections.reverse(result);}
        return result;
    }

    private List<OrganizationEntity> accessOrganizations(){
        EnterpriseIdentityContext.Identity actor=EnterpriseIdentityContext.require();
        // Organization hierarchy access is already bounded by the current identity.
        return organizations.findAll().stream()
                .filter(o->access.isDescendantOrSelf(o.getId(),actor.organizationId())).toList();
    }

    private LogGridVO toVo(AuditLogEntity entity){
        LogGridVO vo=new LogGridVO();vo.setOpText(category(entity));vo.setOpDetail(entity.getAction()+" "+entity.getPath());
        vo.setName(entity.getUserId()==null?"匿名":users.findById(entity.getUserId()).map(UserEntity::getName).orElse("未知用户"));
        vo.setIp(StringUtils.defaultString(entity.getRemoteIp()));vo.setTime(entity.getCreatedAt());vo.setSuccess(entity.getStatusCode()<400);
        vo.setMsg(entity.getStatusCode()<400?"":"HTTP "+entity.getStatusCode());return vo;
    }
    private String category(AuditLogEntity entity){
        String path=StringUtils.defaultString(entity.getPath()).toLowerCase(Locale.ROOT);
        if(path.contains("export")||path.contains("download"))return "EXPORT";
        if(path.contains("login")||path.contains("mfa")||path.contains("logout"))return "LOGIN";
        return "GET".equalsIgnoreCase(entity.getAction())?"READ":"WRITE";
    }
}
