package io.dataease.enterprise.security;

import io.dataease.auth.*;
import io.dataease.constant.*;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.utils.WhitelistUtils;
import io.dataease.permission.util.V3UserUtil;
import jakarta.servlet.http.*;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.lang.reflect.Method;
import java.util.*;

@Component
public class EnterpriseApiAuthorizationInterceptor implements HandlerInterceptor {
    private final ResourceAuthorizationService authorization;
    public EnterpriseApiAuthorizationInterceptor(ResourceAuthorizationService authorization){this.authorization=authorization;}

    @Override
    public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler){
        if(!(handler instanceof HandlerMethod method))return true;
        Class<?> controllerType = org.springframework.util.ClassUtils.getUserClass(method.getBeanType());
        // Apply the community feature boundary even to public/whitelisted legacy routes.
        if(disabledCommunityEndpoint(controllerType,method.getMethod().getName())){
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);return false;
        }
        if (MobileReportAccess.exportOperation(controllerType, method.getMethod().getName())
                && MobileReportAccess.restricted(request)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }
        // Share access never authorizes administrative policy controllers, including gateway aliases.
        if(V3UserUtil.getLink()!=null){
            if(shareForbiddenController(controllerType)){
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);return false;
            }
            return true;
        }
        if(WhitelistUtils.match(request.getRequestURI()))return true;
        if(V3UserUtil.getProxy().isProxy()){
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);return false;
        }
        boolean explicitController = AnnotatedElementUtils.hasAnnotation(controllerType, EnterpriseEndpointAccess.class);
        DeApiPath apiPath=findApiPath(method);
        EnterpriseEndpointAccess.Mode explicit = explicitMode(controllerType, method.getMethod());
        if(apiPath==null||apiPath.rt().getMenuId()<=0){
            if(explicitController){
                // Resource-only controllers declare SESSION and enforce object-level access in their services.
                if(explicit == EnterpriseEndpointAccess.Mode.SESSION){
                    EnterpriseIdentityContext.require();
                    return true;
                }
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);return false;
            }
            return true;
        }
        EnterpriseIdentityContext.Identity identity = EnterpriseIdentityContext.require();
        if(explicitController && explicit == EnterpriseEndpointAccess.Mode.UNCLASSIFIED){
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);return false;
        }
        if(identity.systemAdmin())return true;
        // Session-only handlers still run their own object/organization checks.
        if(explicit == EnterpriseEndpointAccess.Mode.SESSION)return true;
        if(!explicitController && explicit == EnterpriseEndpointAccess.Mode.UNCLASSIFIED && isPersonalEndpoint(method))return true;
        DePermit permit=findPermit(method);
        AuthEnum required=explicit == EnterpriseEndpointAccess.Mode.UNCLASSIFIED
                ? requiredPermission(method,request) : AuthEnum.valueOf(explicit.name());
        long menuId=apiPath.rt().getMenuId();
        if(apiPath.rt()==AuthResourceEnum.USER && permit!=null && "SYSUSER".equals(permit.busiFlag())) {
            menuId=AuthResourceEnum.SYSUSER.getMenuId();
        }
        if(!authorization.check(new io.dataease.api.permissions.auth.dto.BusiPerCheckDTO(menuId,BusiResourceEnum.MENU,required))){
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);return false;
        }
        return true;
    }

    /** Administrative handlers are never share endpoints, regardless of their route alias. */
    static boolean shareForbiddenController(Class<?> controller){
        String type=controller.getName();
        return type.startsWith("io.dataease.enterprise.web.")
                &&!Set.of("io.dataease.enterprise.web.QueryPolicyServer",
                          "io.dataease.enterprise.web.EnterpriseCapabilityServer").contains(type);
    }

    static boolean disabledCommunityEndpoint(Class<?> controller,String method){
        String type=controller.getName();
        if(type.equals("io.dataease.enterprise.web.EnterpriseAuthenticationSettingServer"))
            return !method.equals("status");
        return type.equals("io.dataease.enterprise.web.EnterpriseLoginServer")&&method.equals("platformLogin")
                ||type.equals("io.dataease.enterprise.web.EnterpriseUserServer")&&method.equals("createPlatform");
    }

    static EnterpriseEndpointAccess.Mode explicitMode(Class<?> controllerType, Method method) {
        Method specific = AopUtils.getMostSpecificMethod(method, controllerType);
        EnterpriseEndpointAccess access = AnnotatedElementUtils.findMergedAnnotation(specific, EnterpriseEndpointAccess.class);
        return access == null ? EnterpriseEndpointAccess.Mode.UNCLASSIFIED : access.value();
    }

    private DeApiPath findApiPath(HandlerMethod handler){
        Class<?> type=org.springframework.util.ClassUtils.getUserClass(handler.getBeanType());
        DeApiPath annotation=AnnotatedElementUtils.findMergedAnnotation(type,DeApiPath.class);
        if(annotation!=null)return annotation;
        for(Class<?> iface:type.getInterfaces()){annotation=AnnotatedElementUtils.findMergedAnnotation(iface,DeApiPath.class);if(annotation!=null)return annotation;}
        return null;
    }

    private boolean isPersonalEndpoint(HandlerMethod handler) {
        Class<?> type=org.springframework.util.ClassUtils.getUserClass(handler.getBeanType());
        String name=handler.getMethod().getName();
        if(type.getName().equals("io.dataease.enterprise.web.EnterpriseUserServer")){
            return Set.of("info","personInfo","personEdit","ipInfo","switchLanguage","modifyPwd",
                    "byCurOrg","bindStatus","unBind","mfaQr","mfaBound","mfaBind","mfaUnbind",
                    "userLang","orgAdmin","defaultOrgAdmin","proxyClear").contains(name);
        }
        return type.getName().equals("io.dataease.enterprise.web.EnterpriseOrgServer")
                && Set.of("mounted","detail","subOrgs").contains(name);
    }

    private AuthEnum requiredPermission(HandlerMethod handler,HttpServletRequest request){
        DePermit permit=findPermit(handler);
        String marker=permit==null?"":String.join(" ",permit.value()).toUpperCase(Locale.ROOT)+" "+permit.busiFlag().toUpperCase(Locale.ROOT);
        String path=request.getRequestURI().toLowerCase(Locale.ROOT);
        if(marker.contains("AUTH")||path.contains("/permission")||path.contains("/auth/"))return AuthEnum.AUTH;
        if(marker.contains("EXPORT")||path.contains("export")||path.contains("download"))return AuthEnum.EXPORT;
        if(marker.contains("MANAGE")||marker.contains("EDIT")||marker.contains("CREATE")||marker.contains("DELETE")
                || isMutationPath(path) || isMutationMethod(handler.getMethod().getName())
                || Set.of("PUT","PATCH","DELETE").contains(request.getMethod()))return AuthEnum.MANAGE;
        return AuthEnum.READ;
    }

    private DePermit findPermit(HandlerMethod handler){
        DePermit annotation=AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(),DePermit.class);
        if(annotation!=null)return annotation;
        Class<?> type=org.springframework.util.ClassUtils.getUserClass(handler.getBeanType());
        for(Class<?> iface:type.getInterfaces()){
            try{Method m=iface.getMethod(handler.getMethod().getName(),handler.getMethod().getParameterTypes());annotation=AnnotatedElementUtils.findMergedAnnotation(m,DePermit.class);if(annotation!=null)return annotation;}catch(NoSuchMethodException ignored){}
        }
        return null;
    }

    private boolean isMutationMethod(String method){
        // Methods whose HTTP route is historically GET or does not use a conventional verb.
        return Set.of("mountUser","unMountUser","addMembers","removeMember","switchRole","unlock",
                "resetBind","clearErrorRecord","syncApiTable","syncApiDs","setShowFinishPage",
                "updatePublishStatus","recoverToPublished","deleteLogic","copy","fireNow",
                "executeNow","deleteLog","confirmUpload","appendData","truncate").contains(method);
    }

    private boolean isMutationPath(String path){
        return List.of("/save","/create","/edit","/delete","/batchdel","/move","/enable","/reset","/upload","/import","/bind","/unbind","/switch",
                "/update","/rename","/remove","/del","/add","/start","/stop","/execute","/fireNow","/revoke","/truncate","/resend","/recover","/clear")
                .stream().map(x->x.toLowerCase(Locale.ROOT)).anyMatch(path::contains);
    }
}
