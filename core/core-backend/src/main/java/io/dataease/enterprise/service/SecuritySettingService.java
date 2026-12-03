package io.dataease.enterprise.service;

import io.dataease.api.permissions.setting.vo.PerSettingItemVO;
import io.dataease.system.dao.auto.entity.CoreSysSetting;
import io.dataease.system.dao.auto.mapper.CoreSysSettingRepository;
import io.dataease.utils.IDUtils;
import io.dataease.enterprise.security.SecretProtector;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class SecuritySettingService {
    public static final Set<String> BASIC_KEYS=Set.of(
            "security.password.minLength","security.password.maxLength",
            "security.login.maxFailures","security.login.lockMillis","security.session.ttlMillis");
    public static final Set<String> MFA_KEYS=Set.of("security.mfa.required");
    public static final String HMAC_ENABLED="security.hmac.enabled";
    public static final String HMAC_SECRET="security.hmac.secret";

    private final CoreSysSettingRepository repository;
    private final SecretProtector protector;
    public SecuritySettingService(CoreSysSettingRepository repository, SecretProtector protector){
        this.repository=repository;this.protector=protector;
    }

    public String value(String key,String fallback){
        String stored=repository.findByPkey(key).map(CoreSysSetting::getPval).filter(StringUtils::isNotBlank).orElse(null);
        if(stored==null)return fallback;
        if(HMAC_SECRET.equals(key)&&stored.startsWith("enc:"))return protector.reveal(stored.substring(4));
        return stored;
    }
    public int intValue(String key,int fallback){try{return Integer.parseInt(value(key,String.valueOf(fallback)));}catch(NumberFormatException e){return fallback;}}
    public long longValue(String key,long fallback){try{return Long.parseLong(value(key,String.valueOf(fallback)));}catch(NumberFormatException e){return fallback;}}
    public boolean boolValue(String key,boolean fallback){String v=value(key,String.valueOf(fallback));return "true".equalsIgnoreCase(v)||"1".equals(v);}

    public List<PerSettingItemVO> items(Collection<String> keys){
        List<PerSettingItemVO> result=new ArrayList<>();int sort=0;
        for(String key:keys){PerSettingItemVO item=new PerSettingItemVO();item.setPkey(key);item.setPval(value(key,defaultValue(key)));item.setType(type(key));item.setSort(sort++);result.add(item);}
        return result;
    }

    @Transactional
    public void save(String key,String value,String type,int sort){
        if(!allowed(key))throw new IllegalArgumentException("不允许的安全参数: "+key);
        validate(key,value);
        CoreSysSetting setting=repository.findByPkey(key).orElseGet(CoreSysSetting::new);
        if(setting.getId()==null)setting.setId(IDUtils.snowID());
        String stored=HMAC_SECRET.equals(key)?"enc:"+protector.protect(value):value;
        setting.setPkey(key);setting.setPval(stored);setting.setType(type);setting.setSort(sort);repository.save(setting);
    }

    public boolean allowed(String key){return BASIC_KEYS.contains(key)||MFA_KEYS.contains(key)||HMAC_ENABLED.equals(key)||HMAC_SECRET.equals(key);}

    private void validate(String key,String value){
        if(key.equals("security.password.minLength"))range(key,value,8,64);
        else if(key.equals("security.password.maxLength"))range(key,value,16,72);
        else if(key.equals("security.login.maxFailures"))range(key,value,3,20);
        else if(key.equals("security.login.lockMillis"))rangeLong(key,value,60_000L,86_400_000L);
        else if(key.equals("security.session.ttlMillis"))rangeLong(key,value,300_000L,604_800_000L);
        else if(key.equals("security.mfa.required")||key.equals(HMAC_ENABLED)){if(!"true".equalsIgnoreCase(value)&&!"false".equalsIgnoreCase(value)&&!"1".equals(value)&&!"0".equals(value))throw new IllegalArgumentException(key+"必须是布尔值");}
        else if(key.equals(HMAC_SECRET)&&StringUtils.length(value)<32)throw new IllegalArgumentException("HMAC密钥长度不足");
    }
    private void range(String key,String value,int min,int max){try{int n=Integer.parseInt(value);if(n<min||n>max)throw new NumberFormatException();}catch(NumberFormatException e){throw new IllegalArgumentException(key+"超出允许范围");}}
    private void rangeLong(String key,String value,long min,long max){try{long n=Long.parseLong(value);if(n<min||n>max)throw new NumberFormatException();}catch(NumberFormatException e){throw new IllegalArgumentException(key+"超出允许范围");}}
    private String defaultValue(String key){return switch(key){case "security.password.minLength"->"10";case "security.password.maxLength"->"72";case "security.login.maxFailures"->"5";case "security.login.lockMillis"->"900000";case "security.session.ttlMillis"->"28800000";case "security.mfa.required",HMAC_ENABLED->"false";default->"";};}
    private String type(String key){return key.startsWith("security.mfa")?"MFA":key.startsWith("security.hmac")?"HMAC":"BASIC";}
}
