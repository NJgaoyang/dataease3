package io.dataease.enterprise.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.api.permissions.setting.dto.HmacExchangeRequest;
import io.dataease.api.permissions.setting.vo.*;
import io.dataease.enterprise.security.*;
import io.dataease.enterprise.service.SecuritySettingService;
import io.dataease.enterprise.security.EnterpriseAccessService;
import org.apache.commons.lang3.StringUtils;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

@RestController("perSettingServer")
@RequestMapping("/perSetting")
@io.dataease.enterprise.security.EnterpriseEndpointAccess
public class EnterprisePerSettingServer {
    @jakarta.annotation.Resource
    private DataPolicyRevision dataPolicyRevision;
    private final SecuritySettingService settings;
    private final EnterpriseAccessService access;
    private final ObjectMapper mapper;
    private final SecureRandom random=new SecureRandom();

    public EnterprisePerSettingServer(SecuritySettingService settings,EnterpriseAccessService access,ObjectMapper mapper){
        this.settings=settings;this.access=access;this.mapper=mapper;
    }

    @GetMapping("/basic/query")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<PerSettingItemVO> basicSetting(){access.requireSystemAdmin();return settings.items(SecuritySettingService.BASIC_KEYS);}

    @PostMapping({"/baisc/save", "/basic/save"})
    @org.springframework.transaction.annotation.Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void saveBasic(@RequestBody List<Object> values){
        dataPolicyRevision.bump();
        access.requireFreshActor(EnterpriseIdentityContext.require());
        access.requireSystemAdmin();int sort=0;
        for(Object raw:values==null?List.of():values){
            PerSettingItemVO item=mapper.convertValue(raw,PerSettingItemVO.class);
            if(item==null||!SecuritySettingService.BASIC_KEYS.contains(item.getPkey()))continue;
            settings.save(item.getPkey(),item.getPval(),"BASIC",sort++);
        }
        if(settings.intValue("security.password.minLength",10)>settings.intValue("security.password.maxLength",72)) {
            throw new IllegalArgumentException("密码最小长度不能大于最大长度");
        }
    }

    @GetMapping("/baisc/single/{key}")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String singleValue(@PathVariable String key){access.requireSystemAdmin();if(!SecuritySettingService.BASIC_KEYS.contains(key))return "";return settings.value(key,"");}
    @GetMapping("/mfa/query")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<PerSettingItemVO> mfaSetting(){access.requireSystemAdmin();return settings.items(SecuritySettingService.MFA_KEYS);}
    @PostMapping("/mfa/save")
    @org.springframework.transaction.annotation.Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void saveMfa(@RequestBody List<PerSettingItemVO> values){dataPolicyRevision.bump();access.requireFreshActor(EnterpriseIdentityContext.require());access.requireSystemAdmin();int sort=0;for(PerSettingItemVO item:values==null?List.<PerSettingItemVO>of():values)if(SecuritySettingService.MFA_KEYS.contains(item.getPkey()))settings.save(item.getPkey(),item.getPval(),"MFA",sort++);}
    @GetMapping("/mfaStatus")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public Integer mfaStatus(){return settings.boolValue("security.mfa.required",false)?1:0;}

    @GetMapping("/hmac/query")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public List<PerSettingItemVO> hmacSetting(){
        access.requireSystemAdmin();
        PerSettingItemVO enabled=new PerSettingItemVO();enabled.setPkey(SecuritySettingService.HMAC_ENABLED);enabled.setPval(settings.value(SecuritySettingService.HMAC_ENABLED,"false"));enabled.setType("HMAC");enabled.setSort(0);
        return List.of(enabled);
    }
    @PostMapping("/hmac/save")
    @org.springframework.transaction.annotation.Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public void saveHmac(@RequestBody List<PerSettingItemVO> values){dataPolicyRevision.bump();access.requireFreshActor(EnterpriseIdentityContext.require());access.requireSystemAdmin();for(PerSettingItemVO item:values==null?List.<PerSettingItemVO>of():values)if(SecuritySettingService.HMAC_ENABLED.equals(item.getPkey()))settings.save(item.getPkey(),item.getPval(),"HMAC",0);}
    @GetMapping("/hmac/info")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public HmacInfoVO hmacInfo(){HmacInfoVO vo=new HmacInfoVO();vo.setEnabled(settings.boolValue(SecuritySettingService.HMAC_ENABLED,false));return vo;}

    @PostMapping("/hmac/exchange")
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public HmacExchangeVO exchangeHmac(@Valid @RequestBody HmacExchangeRequest request){
        if(request==null||request.getVersion()!=2||!settings.boolValue(SecuritySettingService.HMAC_ENABLED,false))throw new IllegalArgumentException("HMAC交换未启用");
        String secret=ensureHmacSecret();
        try{
            byte[] keyBytes=new byte[32];random.nextBytes(keyBytes);SecretKeySpec aes=new SecretKeySpec(keyBytes,"AES");
            byte[] iv=new byte[12];random.nextBytes(iv);
            Cipher payload=Cipher.getInstance("AES/GCM/NoPadding");payload.init(Cipher.ENCRYPT_MODE,aes,new GCMParameterSpec(128,iv));
            byte[] ciphertext=payload.doFinal(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            PublicKey publicKey=KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(request.getPublicKey())));
            Cipher wrap=Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");wrap.init(Cipher.ENCRYPT_MODE,publicKey);
            HmacExchangeVO vo=new HmacExchangeVO();vo.setEnabled(true);vo.setRequestId(request.getRequestId());
            vo.setEncryptedKey(Base64.getEncoder().encodeToString(wrap.doFinal(keyBytes)));vo.setIv(Base64.getEncoder().encodeToString(iv));vo.setCiphertext(Base64.getEncoder().encodeToString(ciphertext));return vo;
        }catch(GeneralSecurityException e){throw new IllegalArgumentException("HMAC公钥无效",e);}
    }

    @PostMapping("/hmac/refresh")
    @org.springframework.transaction.annotation.Transactional
    @io.dataease.enterprise.security.EnterpriseEndpointAccess(io.dataease.enterprise.security.EnterpriseEndpointAccess.Mode.SESSION)
    public String refreshHmacSecret(){dataPolicyRevision.bump();access.requireFreshActor(EnterpriseIdentityContext.require());access.requireSystemAdmin();byte[] bytes=new byte[48];random.nextBytes(bytes);String value=Base64.getEncoder().encodeToString(bytes);settings.save(SecuritySettingService.HMAC_SECRET,value,"HMAC",1);return "success";}

    private String ensureHmacSecret(){String secret=settings.value(SecuritySettingService.HMAC_SECRET,"");if(StringUtils.isBlank(secret)){byte[] bytes=new byte[48];random.nextBytes(bytes);secret=Base64.getEncoder().encodeToString(bytes);settings.save(SecuritySettingService.HMAC_SECRET,secret,"HMAC",1);}return secret;}
}
