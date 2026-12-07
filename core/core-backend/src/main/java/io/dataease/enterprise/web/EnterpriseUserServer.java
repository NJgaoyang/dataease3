package io.dataease.enterprise.web;

import io.dataease.api.permissions.login.dto.MfaLoginDTO;
import io.dataease.api.permissions.login.vo.MfaQrVO;
import io.dataease.api.permissions.role.dto.UserRequest;
import io.dataease.api.permissions.user.api.UserApi;
import io.dataease.api.permissions.user.dto.*;
import io.dataease.api.permissions.user.vo.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.MembershipRepository;
import io.dataease.enterprise.security.*;
import io.dataease.enterprise.service.*;
import io.dataease.model.KeywordRequest;
import io.dataease.result.PageResult;
import io.dataease.utils.IPUtils;
import io.dataease.utils.RsaUtils;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.*;
import io.dataease.enterprise.security.EnterpriseEndpointAccess;
import static io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.*;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

@RestController("userServer")
@RequestMapping("/user")
@EnterpriseEndpointAccess
public class EnterpriseUserServer implements UserApi {
    private final UserService users;
    private final UserImportService imports;
    private final AuthenticationService authentication;
    private final MembershipService memberships;
    private final MembershipRepository membershipRepository;
    private final EnterpriseAccessService access;

    public EnterpriseUserServer(UserService users, UserImportService imports, AuthenticationService authentication,
                                MembershipService memberships, MembershipRepository membershipRepository,
                                EnterpriseAccessService access) {
        this.users=users; this.imports=imports; this.authentication=authentication; this.memberships=memberships;
        this.membershipRepository=membershipRepository; this.access=access;
    }

    @EnterpriseEndpointAccess(READ)
    @Override public PageResult<UserGridVO> pager(int page,int size,UserGridRequest request){return users.page(page,size,request);}
    @EnterpriseEndpointAccess(READ)
    @Override public PageResult<UserGridVO> memberPager(int page,int size,UserGridRequest request){return users.page(page,size,request);}
    @EnterpriseEndpointAccess(READ)
    @Override public UserFormVO queryById(Long id){return users.form(id);}
    @EnterpriseEndpointAccess(SESSION)
    @Override public UserFormVO personInfo(){return users.form(EnterpriseIdentityContext.require().userId());}
    @EnterpriseEndpointAccess(READ)
    @Override public UserGridVO personSysVariableInfo(Long id){return users.grid(access.requireUserInScope(id));}
    @EnterpriseEndpointAccess(SESSION)
    @Override public CurIpVO ipInfo(){UserFormVO u=personInfo();CurIpVO vo=new CurIpVO();vo.setAccount(u.getAccount());vo.setName(u.getName());vo.setIp(IPUtils.get());return vo;}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public UserCredentialVO create(UserCreator creator){response().setHeader("Cache-Control","no-store");return users.create(creator);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void createPlatform(PlatformUserCreator creator){
        throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
    }
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void edit(UserEditor editor){users.edit(editor,false);}
    @EnterpriseEndpointAccess(SESSION)
    @Override public void personEdit(UserEditor editor){users.edit(editor,true);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void delete(Long id){users.delete(id);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void batchDel(List<Long> ids){if(ids!=null)ids.forEach(users::delete);}
    @EnterpriseEndpointAccess(READ)
    @Override public List<UserItemVO> optionForRole(UserRequest request){return users.usersForRole(request.getRid(),1,500,request,false).getRecords();}
    @EnterpriseEndpointAccess(READ)
    @Override public PageResult<UserItemVO> selectedForRole(int page,int size,UserRequest request){return users.usersForRole(request.getRid(),page,size,request,true);}
    @EnterpriseEndpointAccess(SESSION)
    @Override public CurUserVO info(){return users.current();}
    @EnterpriseEndpointAccess(SESSION)
    @Override public List<UserOptionVO> byCurOrg(){return users.options(EnterpriseIdentityContext.require().organizationId());}
    @EnterpriseEndpointAccess(SESSION)
    @Override public void switchLanguage(LangSwitchRequest request){users.switchLanguage(request==null?null:request.getLang());}
    @EnterpriseEndpointAccess(READ)
    @Override public void excelTemplate(){imports.writeTemplate(response());}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public UserImportVO batchImport(MultipartFile file){response().setHeader("Cache-Control","no-store");return imports.importUsers(file);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void errorRecord(String key){imports.writeErrors(key,response());}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void clearErrorRecord(String key){imports.clearErrors(key);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public String defaultPwd(){throw new IllegalArgumentException("已取消共享初始密码，请使用创建或重置操作签发独立凭据");}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public UserCredentialVO resetPwd(Long id){response().setHeader("Cache-Control","no-store");return users.resetPassword(id);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void unlock(Long id){users.unlock(id);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void enable(EnableSwitchRequest request){users.enable(request);}
    @EnterpriseEndpointAccess(SESSION)
    @Override public void modifyPwd(ModifyPwdRequest request){users.modifyPassword(decrypt(request));}
    @EnterpriseEndpointAccess(READ)
    @Override public CurUserVO queryByAccount(String account){CurUserVO result=users.byAccount(account);access.requireUserInScope(result.getId());return result;}
    @EnterpriseEndpointAccess(MANAGE)
    @Override
    public void adminBind(AdminBindRequest request){
        throw new io.dataease.exception.DEException(
                io.dataease.result.ResultCode.PERMISSION_NO_ACCESS.code(),
                "当前版本不支持外部身份绑定");
    }

    @EnterpriseEndpointAccess(MANAGE)
    @Override
    public void bind(UserBindRequest request){
        throw new io.dataease.exception.DEException(
                io.dataease.result.ResultCode.PERMISSION_NO_ACCESS.code(),
                "旧版直接绑定接口已禁用，请使用受验证的平台绑定流程");
    }
    @EnterpriseEndpointAccess(SESSION)
    @Override
    public void unBind(Integer origin){
        throw io.dataease.exception.DEException.of(io.dataease.exception.ErrorCategory.NOT_FOUND,"i18n_error_resource_not_found");
    }

    @EnterpriseEndpointAccess(SESSION)
    @Override
    public List<Integer> bindStatus(){
        return List.of();
    }
    @EnterpriseEndpointAccess(READ)
    @Override public List<Map<String,Object>> getRecipient(UserReciRequest request){return listUserInfosByIds(getRecipientUserIds(request));}
    @EnterpriseEndpointAccess(SESSION)
    @Override public boolean orgAdmin(){return EnterpriseIdentityContext.require().organizationAdmin();}
    @EnterpriseEndpointAccess(SESSION)
    @Override public boolean defaultOrgAdmin(){return memberships.hasRoleType(EnterpriseIdentityContext.require().userId(),access.requireUser(EnterpriseIdentityContext.require().userId()).getDefaultOrgId(),EnterpriseRoles.ORG_ADMIN);}
    @Override public List<Long> getRecipientUserIds(UserReciRequest request){
        Set<Long> result=new LinkedHashSet<>();
        if(request!=null&&request.getUidList()!=null)result.addAll(request.getUidList());
        if(request!=null&&request.getRidList()!=null)for(Long roleId:request.getRidList())membershipRepository.findByRoleId(roleId).forEach(m->result.add(m.getUserId()));
        return new ArrayList<>(result);
    }
    @Override public List<Long> getUserIdByAccount(String account){return users.visibleUsers(null).stream().filter(u->StringUtils.equalsIgnoreCase(u.getAccount(),account)).map(UserEntity::getId).toList();}
    @Override public List<Long> getUserIdByName(String name){return users.visibleUsers(null).stream().filter(u->StringUtils.containsIgnoreCase(u.getName(),name)).map(UserEntity::getId).toList();}
    @Override public List<Map<String,Object>> listUserInfosByIds(List<Long> ids){
        List<Map<String,Object>> result=new ArrayList<>();
        for(Long id:ids==null?List.<Long>of():ids){try{UserFormVO u=users.form(id);Map<String,Object> item=new LinkedHashMap<>();item.put("id",u.getId());item.put("account",u.getAccount());item.put("name",u.getName());item.put("email",u.getEmail());result.add(item);}catch(RuntimeException ignored){}}
        return result;
    }
    @EnterpriseEndpointAccess(SESSION)
    @Override public MfaQrVO mfaQr(){return authentication.currentMfaQr();}
    @EnterpriseEndpointAccess(SESSION)
    @Override public Boolean mfaBound(){return authentication.mfaBound();}
    @EnterpriseEndpointAccess(SESSION)
    @Override public void mfaBind(MfaLoginDTO dto){authentication.bindMfa(dto);}
    @EnterpriseEndpointAccess(SESSION)
    @Override public String mfaUnbind(String code){return authentication.unbindMfa(code);}
    @EnterpriseEndpointAccess(MANAGE)
    @Override public void resetBind(Long id){authentication.resetMfa(id);}
    @EnterpriseEndpointAccess(SESSION)
    @Override public String userLang(){return access.requireUser(EnterpriseIdentityContext.require().userId()).getLanguage();}
    @Override public List<UserReciVO> getFormatRecipient(List<Long> uidList,List<Long> ridList){
        Set<Long> ids=new LinkedHashSet<>();if(uidList!=null)ids.addAll(uidList);if(ridList!=null)for(Long rid:ridList)membershipRepository.findByRoleId(rid).forEach(m->ids.add(m.getUserId()));
        return ids.stream().map(id->new UserReciVO(id,memberships.roleIds(id,null),access.isSystemAdmin(id),memberships.roleIds(id,null))).toList();
    }
    @EnterpriseEndpointAccess(READ)
    @Override public List<UserOptionVO> query(){return users.options(null);}
    @EnterpriseEndpointAccess(READ)
    @Override public List<UserItem> all(KeywordRequest request){String keyword=request==null?null:request.getKeyword();return users.visibleUsers(null).stream().filter(u->StringUtils.isBlank(keyword)||StringUtils.containsIgnoreCase(u.getName(),keyword)||StringUtils.containsIgnoreCase(u.getAccount(),keyword)).map(this::item).toList();}
    @EnterpriseEndpointAccess(READ)
    @Override public List<UserItem> subOrgUser(List<Long> orgIds){Set<Long> wanted=orgIds==null?Set.of():new HashSet<>(orgIds);return users.visibleUsers(null).stream().filter(u->wanted.isEmpty()||wanted.contains(u.getDefaultOrgId())).map(this::item).toList();}
    @EnterpriseEndpointAccess(SESSION)
    @Override public void proxyClear(){}

    private UserItem item(UserEntity user){UserItem item=new UserItem();item.setId(user.getId());item.setName(user.getName());item.setAccount(user.getAccount());return item;}
    private ModifyPwdRequest decrypt(ModifyPwdRequest request){if(request==null)return null;request.setPwd(decrypt(request.getPwd()));request.setNewPwd(decrypt(request.getNewPwd()));return request;}
    private String decrypt(String value){if(StringUtils.isBlank(value))return value;try{String plain=RsaUtils.decryptStr(value);return StringUtils.isBlank(plain)?value:plain;}catch(RuntimeException ignored){return value;}}
    private HttpServletResponse response(){var attrs=RequestContextHolder.getRequestAttributes();if(attrs instanceof ServletRequestAttributes servlet)return servlet.getResponse();throw new IllegalStateException("HTTP响应不可用");}
}
