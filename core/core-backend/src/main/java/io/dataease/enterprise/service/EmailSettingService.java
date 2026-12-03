package io.dataease.enterprise.service;

import io.dataease.api.system.vo.SettingItemVO;
import io.dataease.enterprise.security.EnterpriseAccessService;
import io.dataease.enterprise.security.SecretProtector;
import io.dataease.system.dao.auto.entity.CoreSysSetting;
import io.dataease.system.dao.auto.mapper.CoreSysSettingRepository;
import io.dataease.utils.IDUtils;
import jakarta.mail.*;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class EmailSettingService {
    private static final String PREFIX = "email.";
    private static final String PASSWORD_KEY = "email.pwd";
    private static final Set<String> ALLOWED = Set.of(
            "email.host","email.port","email.account","email.pwd","email.from",
            "email.reci","email.ssl","email.tsl");

    private final CoreSysSettingRepository repository;
    private final SecretProtector protector;
    private final EnterpriseAccessService access;

    public EmailSettingService(CoreSysSettingRepository repository, SecretProtector protector,
                               EnterpriseAccessService access) {
        this.repository = repository;
        this.protector = protector;
        this.access = access;
    }

    public List<SettingItemVO> query() {
        access.requireSystemAdmin();
        Map<String, CoreSysSetting> stored = new HashMap<>();
        repository.findAll().stream().filter(s -> s.getPkey().startsWith(PREFIX))
                .forEach(s -> stored.put(s.getPkey(), s));
        List<SettingItemVO> result = new ArrayList<>();
        int sort = 1;
        for (String key : List.of("email.host","email.port","email.account","email.pwd",
                "email.from","email.reci","email.ssl","email.tsl")) {
            CoreSysSetting item = stored.get(key);
            SettingItemVO vo = new SettingItemVO();
            vo.setPkey(key);
            vo.setPval(PASSWORD_KEY.equals(key) ? "" : item == null ? defaultValue(key) : item.getPval());
            vo.setType(item == null ? (PASSWORD_KEY.equals(key) ? "pwd" : "text") : item.getType());
            vo.setSort(item == null ? sort : item.getSort());
            result.add(vo);
            sort++;
        }
        return result;
    }

    @Transactional
    public void save(List<SettingItemVO> values) {
        access.requireSystemAdmin();
        if (values == null) return;
        for (SettingItemVO item : values) {
            if (item == null || !ALLOWED.contains(item.getPkey())) continue;
            String value = StringUtils.defaultString(item.getPval());
            if (PASSWORD_KEY.equals(item.getPkey()) && value.isBlank()) {
                continue; // keep existing password when UI sends an empty masked field
            }
            validateValue(item.getPkey(), value);
            CoreSysSetting entity = repository.findByPkey(item.getPkey()).orElseGet(CoreSysSetting::new);
            if (entity.getId() == null) entity.setId(IDUtils.snowID());
            entity.setPkey(item.getPkey());
            entity.setPval(PASSWORD_KEY.equals(item.getPkey()) ? "enc:" + protector.protect(value) : value);
            entity.setType(StringUtils.defaultIfBlank(item.getType(), PASSWORD_KEY.equals(item.getPkey()) ? "pwd" : "text"));
            entity.setSort(item.getSort() == null ? 0 : item.getSort());
            repository.save(entity);
        }
    }

    public void validate(List<SettingItemVO> supplied) {
        access.requireSystemAdmin();
        Settings settings = resolve(supplied);
        try (Transport transport = mailSession(settings).getTransport("smtp")) {
            connect(transport, settings);
        } catch (MessagingException e) {
            throw new IllegalArgumentException("SMTP连接验证失败: " + safeMessage(e), e);
        }
    }

    public void sendText(String subject, String body, Collection<String> recipients) {
        Settings settings = resolve(null);
        List<String> target = recipients == null ? List.of() : recipients.stream()
                .filter(StringUtils::isNotBlank).map(String::trim).distinct().toList();
        if (target.isEmpty() && StringUtils.isNotBlank(settings.recipient())) {
            target = Arrays.stream(settings.recipient().split("[,;，；]"))
                    .map(String::trim).filter(StringUtils::isNotBlank).distinct().toList();
        }
        if (target.isEmpty()) throw new IllegalStateException("未配置邮件收件人");
        try {
            Session session = mailSession(settings);
            MimeMessage message = new MimeMessage(session);
            String sender = StringUtils.defaultIfBlank(settings.from(), settings.account());
            if (StringUtils.isBlank(sender)) throw new IllegalStateException("未配置邮件发件人");
            message.setFrom(new InternetAddress(sender));
            for (String to : target) message.addRecipient(Message.RecipientType.TO, new InternetAddress(to));
            message.setSubject(StringUtils.defaultString(subject), StandardCharsets.UTF_8.name());
            message.setText(StringUtils.defaultString(body), StandardCharsets.UTF_8.name());
            try (Transport transport = session.getTransport("smtp")) {
                connect(transport, settings);
                transport.sendMessage(message, message.getAllRecipients());
            }
        } catch (MessagingException e) {
            throw new IllegalStateException("邮件发送失败: " + safeMessage(e), e);
        }
    }

    private Settings resolve(List<SettingItemVO> supplied) {
        Map<String,String> map = new HashMap<>();
        for (String key : ALLOWED) {
            repository.findByPkey(key).ifPresent(s -> map.put(key, decode(key, s.getPval())));
        }
        if (supplied != null) {
            for (SettingItemVO item : supplied) {
                if (item == null || !ALLOWED.contains(item.getPkey())) continue;
                String value = StringUtils.defaultString(item.getPval());
                if (PASSWORD_KEY.equals(item.getPkey()) && value.isBlank()) continue;
                map.put(item.getPkey(), value);
            }
        }
        String host = StringUtils.trimToEmpty(map.get("email.host"));
        int port;
        try { port = Integer.parseInt(StringUtils.defaultIfBlank(map.get("email.port"), "25")); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("SMTP端口无效"); }
        if (host.isBlank()) throw new IllegalArgumentException("SMTP主机不能为空");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("SMTP端口无效");
        return new Settings(host, port, StringUtils.trimToEmpty(map.get("email.account")),
                StringUtils.defaultString(map.get(PASSWORD_KEY)), StringUtils.trimToEmpty(map.get("email.from")),
                StringUtils.trimToEmpty(map.get("email.reci")), bool(map.get("email.ssl")), bool(map.get("email.tsl")));
    }

    private Session mailSession(Settings settings) {
        Properties props = new Properties();
        props.setProperty("mail.smtp.host", settings.host());
        props.setProperty("mail.smtp.port", String.valueOf(settings.port()));
        props.setProperty("mail.smtp.auth", String.valueOf(StringUtils.isNotBlank(settings.account())));
        props.setProperty("mail.smtp.ssl.enable", String.valueOf(settings.ssl()));
        props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        props.setProperty("mail.smtp.starttls.enable", String.valueOf(settings.tls()));
        props.setProperty("mail.smtp.starttls.required", String.valueOf(settings.tls()));
        props.setProperty("mail.smtp.connectiontimeout", "10000");
        props.setProperty("mail.smtp.timeout", "10000");
        props.setProperty("mail.smtp.writetimeout", "10000");
        return Session.getInstance(props);
    }

    private void connect(Transport transport, Settings settings) throws MessagingException {
        if (StringUtils.isBlank(settings.account())) transport.connect(settings.host(), settings.port(), null, null);
        else transport.connect(settings.host(), settings.port(), settings.account(), settings.password());
    }

    private String decode(String key, String value) {
        if (!PASSWORD_KEY.equals(key) || StringUtils.isBlank(value)) return StringUtils.defaultString(value);
        if (value.startsWith("enc:")) return protector.reveal(value.substring(4));
        return value;
    }

    private void validateValue(String key, String value) {
        if ("email.port".equals(key)) {
            try {
                int port = Integer.parseInt(value);
                if (port < 1 || port > 65535) throw new NumberFormatException();
            } catch (NumberFormatException e) { throw new IllegalArgumentException("SMTP端口无效"); }
        }
        if (("email.ssl".equals(key) || "email.tsl".equals(key))
                && !Set.of("true","false").contains(value.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException(key + "必须是布尔值");
        }
        if (value.length() > 4096) throw new IllegalArgumentException(key + "长度过大");
    }

    private boolean bool(String value) { return "true".equalsIgnoreCase(StringUtils.defaultString(value)); }
    private String defaultValue(String key) { return switch (key) {
        case "email.port" -> "25";
        case "email.ssl","email.tsl" -> "false";
        default -> "";
    }; }
    private String safeMessage(Exception e) {
        String text = StringUtils.defaultString(e.getMessage(), e.getClass().getSimpleName());
        return text.length() > 300 ? text.substring(0, 300) : text;
    }

    private record Settings(String host,int port,String account,String password,String from,
                            String recipient,boolean ssl,boolean tls) { }
}
