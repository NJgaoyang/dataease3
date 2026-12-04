package io.dataease.enterprise.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.permissions.auth.dto.BusiPerCheckDTO;
import io.dataease.api.spreadsheet.dto.*;
import io.dataease.api.spreadsheet.vo.*;
import io.dataease.constant.AuthEnum;
import io.dataease.constant.AuthResourceEnum;
import io.dataease.constant.BusiResourceEnum;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.exception.DEException;
import io.dataease.exception.ErrorCategory;
import io.dataease.model.BusiNodeRequest;
import io.dataease.model.ResourceDeleteRequest;
import io.dataease.utils.IDUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Independent community workbook persistence. Never executes SQL supplied by a workbook. */
@Service
public class CommunitySpreadsheetService {
    static final int UNPUBLISHED=0,PUBLISHED=1,SAVED_UNPUBLISHED=2;
    private static final int MAX_WORKBOOK_BYTES=16*1024*1024;
    private final CommunitySpreadsheetRepository sheets;
    private final CommunitySpreadsheetContentRepository content;
    private final ResourceAuthorizationService authorization;
    private final EnterpriseAccessService access;
    private final DataPolicyRevision policy;
    private final ObjectMapper json;

    public CommunitySpreadsheetService(CommunitySpreadsheetRepository sheets,CommunitySpreadsheetContentRepository content,
            ResourceAuthorizationService authorization,EnterpriseAccessService access,DataPolicyRevision policy,ObjectMapper json){
        this.sheets=sheets;this.content=content;this.authorization=authorization;this.access=access;this.policy=policy;this.json=json;
    }

    private EnterpriseIdentityContext.Identity actor(){
        var identity = EnterpriseIdentityContext.require();
        if (!identity.mfaVerified() || io.dataease.permission.util.V3UserUtil.getLink() != null
                || io.dataease.permission.util.V3UserUtil.getProxy().isProxy()) throw access.forbidden();
        return identity;
    }
    private void write(){policy.bump();access.requireFreshActor(actor());}
    private void require(Long id,AuthEnum permission){
        authorization.require(new BusiPerCheckDTO(id,BusiResourceEnum.SPREADSHEET,permission));
    }
    private boolean menuManage(){
        return authorization.check(new BusiPerCheckDTO(AuthResourceEnum.SPREADSHEET.getMenuId(),BusiResourceEnum.MENU,AuthEnum.MANAGE));
    }
    private CommunitySpreadsheetEntity find(Long id){
        if(id==null||id<=0)throw invalid();
        return sheets.findByIdAndOrganizationId(id,actor().organizationId()).orElseThrow(this::missing);
    }
    private CommunitySpreadsheetEntity checked(Long id,AuthEnum permission){
        var item=find(id);require(id,permission);return item;
    }
    private CommunitySpreadsheetEntity sheet(Long id,AuthEnum permission){
        var item=checked(id,permission);if(item.isFolder())throw invalid();return item;
    }
    private CommunitySpreadsheetContentEntity document(Long id){return content.findById(id).orElseThrow(this::missing);}
    private Long parent(Long pid){
        if(pid==null||pid==0L){if(!menuManage())throw access.forbidden();return 0L;}
        var folder=checked(pid,AuthEnum.MANAGE);if(!folder.isFolder())throw invalid();return folder.getId();
    }
    private String name(String value){
        if(value==null||value.isBlank()||value.strip().length()>128)throw invalid();
        return value.strip();
    }
    private boolean duplicate(Long pid,String name,Long id){
        return sheets.findByOrganizationIdAndParentIdAndName(actor().organizationId(),pid,name)
                .filter(s->!Objects.equals(s.getId(),id)).isPresent();
    }
    private void available(Long pid,String name,Long id){if(duplicate(pid,name,id))throw new IllegalArgumentException("同级资源名称已存在");}
    private void touch(CommunitySpreadsheetEntity item){
        item.setUpdatedBy(actor().userId());item.setUpdatedAt(System.currentTimeMillis());
        item.setRevision(Math.incrementExact(item.getRevision()));
    }
    private void version(CommunitySpreadsheetEntity item,Integer version){
        if(version==null||version!=item.getRevision())throw DEException.of(ErrorCategory.CONFLICT,"i18n_error_version_conflict");
    }
    private void optionalVersion(CommunitySpreadsheetEntity item,Integer version){if(version!=null)version(item,version);}
    private void register(CommunitySpreadsheetEntity item,boolean created){
        authorization.recordPersisted(BusiResourceEnum.SPREADSHEET,item.getId(),item.getParentId(),item.getName(),!item.isFolder(),created);
    }
    private String workbook(String value){
        if(value==null||value.length()>MAX_WORKBOOK_BYTES||value.getBytes(StandardCharsets.UTF_8).length>MAX_WORKBOOK_BYTES)throw invalid();
        try{var tree=json.readTree(value);if(tree==null||!tree.isObject())throw invalid();return value;}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw invalid();}
    }
    private String remark(String value){
        if(value==null)return "";
        if(value.length()>1024)throw invalid();
        return value;
    }

    @Transactional
    public SpreadsheetVO createFolder(SpreadsheetCreator request){
        if(request==null)throw invalid();write();
        return create(request.getName(),request.getPid(),request.getOrgId(),true,null,null);
    }
    @Transactional
    public SpreadsheetVO create(SpreadsheetEditor request){
        if(request==null)throw invalid();write();
        return create(request.getName(),request.getPid(),request.getOrgId(),false,workbook(request.getSheetData()),request.getRemark());
    }
    private SpreadsheetVO create(String proposed,Long pid,Long organization,boolean folder,String data,String note){
        var identity=actor();
        if(organization!=null&&!Objects.equals(organization,identity.organizationId()))throw access.forbidden();
        Long target=parent(pid);
        String title=name(proposed);available(target,title,null);
        var item=new CommunitySpreadsheetEntity();
        item.setId(IDUtils.snowID());item.setOrganizationId(identity.organizationId());item.setParentId(target);
        item.setName(title);item.setFolder(folder);item.setStatus(UNPUBLISHED);item.setRevision(1);
        item.setCreatedBy(identity.userId());item.setUpdatedBy(identity.userId());
        item.setCreatedAt(System.currentTimeMillis());item.setUpdatedAt(item.getCreatedAt());
        sheets.save(item);register(item,true);
        if(folder)return view(item,null,false);
        var doc=new CommunitySpreadsheetContentEntity();doc.setId(item.getId());
        doc.setDraftData(data);doc.setDraftRemark(remark(note));content.save(doc);
        return view(item,doc,false);
    }

    @Transactional
    public SpreadsheetVO update(SpreadsheetEditor request){
        if(request==null)throw invalid();write();
        var item=sheet(request.getId(),AuthEnum.MANAGE);
        version(item,request.getVersion());
        if(request.getOrgId()!=null&&!Objects.equals(request.getOrgId(),item.getOrganizationId()))throw access.forbidden();
        var doc=document(item.getId());
        if(request.getPid()!=null&&!Objects.equals(request.getPid(),item.getParentId()))moveTo(item,request.getPid());
        if(request.getName()!=null){String title=name(request.getName());available(item.getParentId(),title,item.getId());item.setName(title);}
        if(request.getSheetData()!=null)doc.setDraftData(workbook(request.getSheetData()));
        if(request.getRemark()!=null)doc.setDraftRemark(remark(request.getRemark()));
        item.setStatus(afterDraftSave(item.getStatus()));
        touch(item);register(item,false);sheets.save(item);content.save(doc);
        return view(item,doc,false);
    }
    static int afterDraftSave(int current){return current==UNPUBLISHED?UNPUBLISHED:SAVED_UNPUBLISHED;}

    @Transactional(readOnly=true)
    public SpreadsheetVO get(Long id,boolean edit){
        var item=sheet(id,edit?AuthEnum.MANAGE:AuthEnum.READ);
        if(!edit&&item.getStatus()==UNPUBLISHED)throw missing();
        var doc=document(id);
        if(!edit&&doc.getPublishedData().isEmpty())throw missing();
        return view(item,doc,!edit);
    }
    @Transactional(readOnly=true)
    public List<SpreadsheetTreeVO> tree(BusiNodeRequest request){
        var identity=actor();
        var all=sheets.findByOrganizationIdOrderByNameAscIdAsc(identity.organizationId());
        Map<Long,SpreadsheetTreeVO> nodes=new LinkedHashMap<>();
        for(var item:all){
            if(!item.isFolder()&&request!=null&&Boolean.FALSE.equals(request.getLeaf()))continue;
            var permission=authorization.permissionFor(identity.userId(),identity.organizationId(),item.getId(),BusiResourceEnum.SPREADSHEET);
            int weight=permission.getWeight();
            if(weight<AuthEnum.READ.getWeight()||request!=null&&request.getWeight()!=null&&weight<request.getWeight())continue;
            if(!item.isFolder()&&item.getStatus()==UNPUBLISHED&&weight<AuthEnum.MANAGE.getWeight())continue;
            var node=new SpreadsheetTreeVO();node.setId(item.getId());node.setName(item.getName());node.setPid(item.getParentId());
            node.setNodeType(item.isFolder()?"folder":"sheet");node.setLeaf(!item.isFolder());
            node.setStatus(item.getStatus());node.setExtraFlag1(item.getStatus());node.setWeight(weight);
            node.setCreateTime(item.getCreatedAt());node.setChildren(new ArrayList<>());nodes.put(item.getId(),node);
        }
        var root=new SpreadsheetTreeVO();root.setId(0L);root.setPid(0L);root.setName("root");root.setNodeType("folder");
        root.setLeaf(false);root.setWeight(menuManage()?AuthEnum.MANAGE.getWeight():AuthEnum.READ.getWeight());root.setChildren(new ArrayList<>());
        for(var node:nodes.values()){
            var parent=nodes.get(node.getPid());
            if(parent==null||Boolean.TRUE.equals(parent.getLeaf())){node.setPid(0L);root.getChildren().add(node);}
            else parent.getChildren().add(node);
        }
        assignLevels(root,0,new HashSet<>());
        return List.of(root);
    }
    private void assignLevels(SpreadsheetTreeVO node,int level,Set<Long> seen){
        if(!seen.add(node.getId())||level>128)throw invalid();
        node.setLevel(level);
        for(var child:node.getChildren())assignLevels(child,level+1,seen);
        seen.remove(node.getId());
    }

    @Transactional
    public void move(SpreadsheetEditor request){
        if(request==null)throw invalid();write();
        var item=checked(request.getId(),AuthEnum.MANAGE);
        moveTo(item,request.getPid());touch(item);register(item,false);sheets.save(item);
    }
    private void moveTo(CommunitySpreadsheetEntity item,Long pid){
        Long target=parent(pid);Long cursor=target;Set<Long> seen=new HashSet<>();
        while(cursor!=0L){
            if(!seen.add(cursor)||Objects.equals(cursor,item.getId())||seen.size()>128)throw invalid();
            cursor=find(cursor).getParentId();
        }
        available(target,item.getName(),item.getId());item.setParentId(target);
    }
    @Transactional
    public void rename(SpreadsheetEditor request){
        if(request==null)throw invalid();write();
        var item=checked(request.getId(),AuthEnum.MANAGE);
        String title=name(request.getName());available(item.getParentId(),title,item.getId());
        item.setName(title);touch(item);register(item,false);sheets.save(item);
    }
    @Transactional(readOnly=true)
    public boolean nameCheck(SpreadsheetEditor request){
        if(request==null)throw invalid();
        return duplicate(parent(request.getPid()),name(request.getName()),request.getId());
    }
    @Transactional
    public void delete(ResourceDeleteRequest request){
        if(request==null||Boolean.TRUE.equals(request.getRootOrgNode()))throw invalid();write();
        var root=checked(request.getId(),AuthEnum.MANAGE);
        var queue=new ArrayDeque<CommunitySpreadsheetEntity>();queue.add(root);
        var ordered=new ArrayList<CommunitySpreadsheetEntity>();Set<Long> seen=new HashSet<>();
        while(!queue.isEmpty()){
            var item=queue.removeFirst();
            if(!seen.add(item.getId())||seen.size()>10000)throw invalid();
            require(item.getId(),AuthEnum.MANAGE);ordered.add(item);
            queue.addAll(sheets.findByOrganizationIdAndParentId(item.getOrganizationId(),item.getId()));
        }
        Collections.reverse(ordered);
        for(var item:ordered){
            if(!item.isFolder())content.deleteById(item.getId());
            sheets.delete(item);authorization.forgetPersisted(BusiResourceEnum.SPREADSHEET,item.getId());
        }
    }
    @Transactional
    public SpreadsheetVO updateStatus(SpreadsheetEditor request){
        if(request==null||request.getStatus()==null)throw invalid();write();
        var item=sheet(request.getId(),AuthEnum.MANAGE);optionalVersion(item,request.getVersion());
        var doc=document(item.getId());
        if(request.getStatus()==PUBLISHED){
            doc.setPublishedData(doc.getDraftData());doc.setPublishedParams(doc.getDraftParams());
            doc.setPublishedRemark(doc.getDraftRemark());item.setStatus(PUBLISHED);
        }else if(request.getStatus()==UNPUBLISHED){
            doc.setPublishedData("");doc.setPublishedParams("");doc.setPublishedRemark("");item.setStatus(UNPUBLISHED);
        }else throw invalid();
        touch(item);sheets.save(item);content.save(doc);return view(item,doc,false);
    }
    @Transactional
    public SpreadsheetVO recover(SpreadsheetEditor request){
        if(request==null)throw invalid();write();
        var item=sheet(request.getId(),AuthEnum.MANAGE);optionalVersion(item,request.getVersion());
        var doc=document(item.getId());
        if(item.getStatus()==UNPUBLISHED||doc.getPublishedData().isEmpty())throw invalid();
        doc.setDraftData(doc.getPublishedData());doc.setDraftParams(doc.getPublishedParams());doc.setDraftRemark(doc.getPublishedRemark());
        item.setStatus(PUBLISHED);touch(item);sheets.save(item);content.save(doc);return view(item,doc,false);
    }

    @Transactional(readOnly=true)
    public SpreadsheetOuterParamsDTO outerParams(Long id,boolean edit){
        var item=sheet(id,edit?AuthEnum.MANAGE:AuthEnum.READ);
        if(!edit&&item.getStatus()==UNPUBLISHED)throw missing();
        var doc=document(id);
        return params(id,edit?doc.getDraftParams():doc.getPublishedParams());
    }
    @Transactional
    public SpreadsheetOuterParamsDTO saveOuterParams(SpreadsheetOuterParamsDTO request){
        if(request==null||request.getChecked()==null||request.getOuterParamsInfoArray()==null)throw invalid();write();
        var item=sheet(request.getSpreadsheetId(),AuthEnum.MANAGE);var doc=document(item.getId());
        try{
            String value=json.writeValueAsString(request);if(value.length()>256000)throw invalid();
            doc.setDraftParams(value);item.setStatus(afterDraftSave(item.getStatus()));
            content.save(doc);sheets.save(item);return params(item.getId(),value);
        }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw invalid();}
    }
    private SpreadsheetOuterParamsDTO params(Long id,String value){
        if(value.isEmpty()){
            var dto=new SpreadsheetOuterParamsDTO();dto.setSpreadsheetId(id);dto.setChecked(false);dto.setOuterParamsInfoArray(List.of());return dto;
        }
        try{var dto=json.readValue(value,SpreadsheetOuterParamsDTO.class);dto.setSpreadsheetId(id);return dto;}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw invalid();}
    }
    private SpreadsheetVO view(CommunitySpreadsheetEntity item,CommunitySpreadsheetContentEntity doc,boolean published){
        var vo=new SpreadsheetVO();vo.setId(item.getId());vo.setName(item.getName());vo.setPid(item.getParentId());
        vo.setNodeType(item.isFolder()?"folder":"sheet");vo.setOrgId(item.getOrganizationId());vo.setVersion(item.getRevision());
        vo.setStatus(item.getStatus());vo.setCreateTime(item.getCreatedAt());vo.setUpdateTime(item.getUpdatedAt());
        vo.setCreateBy(item.getCreatedBy().toString());vo.setUpdateBy(item.getUpdatedBy().toString());
        vo.setCreator(vo.getCreateBy());vo.setUpdater(vo.getUpdateBy());vo.setFavorite(false);
        if(doc!=null){vo.setSheetData(published?doc.getPublishedData():doc.getDraftData());
            vo.setRemark(published?doc.getPublishedRemark():doc.getDraftRemark());}
        return vo;
    }
    private DEException invalid(){return DEException.of(ErrorCategory.VALIDATION,"i18n_error_invalid_parameter");}
    private DEException missing(){return DEException.of(ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");}
}
