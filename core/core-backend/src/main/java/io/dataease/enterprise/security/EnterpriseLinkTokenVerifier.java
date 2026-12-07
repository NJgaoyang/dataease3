package io.dataease.enterprise.security;

import com.auth0.jwt.JWT;
import io.dataease.constant.AuthConstant;
import io.dataease.permission.model.LinkIdentity;
import io.dataease.permission.template.LinkTokenVerifier;
import io.dataease.share.dao.auto.entity.XpackShare;
import io.dataease.share.dao.auto.mapper.XpackShareRepository;
import io.dataease.share.manage.*;
import io.dataease.share.util.LinkTokenUtil;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.Locale;

public class EnterpriseLinkTokenVerifier implements LinkTokenVerifier {
    private final XpackShareRepository shares;
    private final ShareSecretManage secrets;
    private final ShareTicketManage tickets;
    private final ShareAuthorizationManage authorization;

    public EnterpriseLinkTokenVerifier(XpackShareRepository shares,ShareSecretManage secrets,
                                       ShareTicketManage tickets,ShareAuthorizationManage authorization){
        this.shares=shares;this.secrets=secrets;this.tickets=tickets;this.authorization=authorization;
    }

    @Override
    public LinkIdentity verify(String token){
        if(StringUtils.isBlank(token))throw new IllegalArgumentException("Missing link token");
        var unverified=JWT.decode(token);
        Long shareId=unverified.getClaim("shareId").asLong();
        XpackShare share=shareId==null?null:shares.findById(shareId).orElse(null);
        if(share==null)throw new IllegalArgumentException("Share unavailable");
        Long verifiedOrganization = authorization.requireValidShare(share);
        var verified=LinkTokenUtil.verify(token,share,secrets.getDefaultPwd());
        Long ticketId=verified.getClaim("ticketId").asLong();
        tickets.verifyTokenTicket(ticketId,share);
        return new LinkIdentity(share.getId(),share.getCreator(),share.getResourceId(),verifiedOrganization);
    }

    @Override
    public void checkRequestPath(String uri,String method){
        String path=StringUtils.defaultString(uri).toLowerCase(Locale.ROOT);
        String prefix=AuthConstant.DE_API_PREFIX.toLowerCase(Locale.ROOT);
        if(path.startsWith(prefix+"/"))path=path.substring(prefix.length());
        String verb=StringUtils.defaultString(method).toUpperCase(Locale.ROOT);
        if(List.of("DELETE","PUT","PATCH").contains(verb))throw new IllegalArgumentException("Share is read-only");
        if(path.startsWith("/user")||path.startsWith("/org")||path.startsWith("/role")
                ||path.startsWith("/auth")||path.startsWith("/resourceauth")
                ||path.startsWith("/datasource")||path.startsWith("/plugin")
                ||path.startsWith("/sys/")||path.startsWith("/sysparameter")
                ||path.startsWith("/setting")||path.startsWith("/enterprise/")
                ||path.startsWith("/dataset/rowpermissions")||path.startsWith("/dataset/columnpermissions")){
            throw new IllegalArgumentException("Path outside share scope");
        }
    }
}
