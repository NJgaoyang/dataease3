package io.dataease.enterprise.alert;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.dataease.enterprise.domain.MetricAlertChannel;
import io.dataease.enterprise.security.SecretProtector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
public class DingRobot {
    private static final Logger LOG = LoggerFactory.getLogger(DingRobot.class);
    static final String ENDPOINT = "https://oapi.dingtalk.com/robot/send?access_token=";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{16,256}");
    private final SecretProtector protector;
    private final Transport transport;
    private static final ObjectMapper JSON = new ObjectMapper();

    interface Transport { Reply post(HttpRequest request) throws IOException, InterruptedException; }
    record Reply(int status, String body) {}
    record Delivery(boolean sent, String message) {}

    @org.springframework.beans.factory.annotation.Autowired
    public DingRobot(SecretProtector protector) {
        this.protector = protector;
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        transport = request -> {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
            return new Reply(response.statusCode(), response.body());
        };
    }

    DingRobot(SecretProtector protector, Transport transport) {
        this.protector = protector;
        this.transport = transport;
    }

    void configure(MetricAlertChannel channel, String webhook, String secret) {
        AlertSpec.check(webhook != null && webhook.startsWith(ENDPOINT));
        String token = webhook.substring(ENDPOINT.length());
        AlertSpec.check(TOKEN.matcher(token).matches());
        AlertSpec.check(secret == null || secret.isBlank() || secret.matches("SEC[A-Za-z0-9_-]{12,250}"));
        channel.setProtectedToken(protector.protect(token));
        channel.setProtectedSecret(secret == null || secret.isBlank() ? "" : protector.protect(secret));
    }

    private URI target(MetricAlertChannel channel) throws Exception {
        String token = protector.reveal(channel.getProtectedToken());
        AlertSpec.check(token != null && TOKEN.matcher(token).matches());
        String url = ENDPOINT + token;
        String secret = protector.reveal(channel.getProtectedSecret());
        if (secret != null && !secret.isBlank()) {
            long timestamp = System.currentTimeMillis();
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            byte[] signature = mac.doFinal((timestamp + "\n" + secret).getBytes(UTF_8));
            url += "&timestamp=" + timestamp + "&sign=" + URLEncoder.encode(Base64.getEncoder().encodeToString(signature), UTF_8);
        }
        return URI.create(url);
    }

    // 只映射已知原因，不把钉钉原文中的请求地址、签名或出口 IP 带入日志和页面。
    private static String securityHint(String message) {
        String reason = message.toLowerCase(Locale.ROOT);
        if (reason.contains("keyword") || reason.contains("关键词") || reason.contains("关键字")) {
            return "请核对机器人自定义关键词，测试和告警消息均含“指标告警”";
        }
        if (reason.contains("whitelist") || reason.contains("白名单")) return "请检查服务器出口 IP 是否已加入机器人白名单";
        if (reason.contains("sign not match") || reason.contains("签名") || reason.contains("加签")) {
            return "请核对机器人加签密钥与通知渠道配置";
        }
        if (reason.contains("timestamp") || reason.contains("时间戳")) return "请检查服务器时间是否同步";
        return "请核对机器人关键词、加签配置和出口 IP 白名单";
    }

    private static Delivery failed(MetricAlertChannel channel, String reason, String message) {
        // 异常和响应原文可能包含机器人地址、签名或消息正文。
        LOG.warn("DING_DELIVERY_FAILED channelId={} reason={}", channel.getId(), reason);
        return new Delivery(false, message);
    }

    private static boolean unresolved(Throwable ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            if (cause instanceof UnknownHostException || cause instanceof UnresolvedAddressException) return true;
        }
        return false;
    }

    Delivery send(MetricAlertChannel channel, String content, Runnable authorize) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            authorize.run();
            HttpRequest request;
            try {
                var body = JSON.writeValueAsString(Map.of("msgtype", "text", "text", Map.of("content", content)));
                request = HttpRequest.newBuilder(target(channel)).timeout(Duration.ofSeconds(8))
                        .header("Content-Type", "application/json;charset=UTF-8")
                        .POST(HttpRequest.BodyPublishers.ofString(body, UTF_8)).build();
            } catch (SecurityException ex) {
                return failed(channel, "CREDENTIAL_DECRYPT", "未发送，无法解密机器人凭据，请核对部署前的加密密钥或重新添加机器人");
            } catch (Exception ex) {
                return failed(channel, "REQUEST_SETUP", "未发送，无法生成钉钉请求，请核对机器人地址和加签配置");
            }

            try {
                var reply = transport.post(request);
                if (reply.status() == 200) {
                    if (reply.body() == null || reply.body().isBlank()) return invalidResponse(channel);
                    var result = JSON.readTree(reply.body());
                    var error = result.path("errcode");
                    if (!error.isIntegralNumber() || !error.canConvertToLong()) return invalidResponse(channel);
                    long code = error.longValue();
                    if (code == 0) return new Delivery(true, "发送成功");
                    if (code != -1 || attempt == 3) {
                        String hint = code == 310000 ? "，" + securityHint(result.path("errmsg").asText("")) : "";
                        return failed(channel, "DING_" + code, "钉钉错误码 " + code + hint);
                    }
                } else if ((reply.status() < 500 && reply.status() != 429) || attempt == 3) {
                    return failed(channel, "HTTP_" + reply.status(), "钉钉接口返回 HTTP " + reply.status());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return failed(channel, "INTERRUPTED", "发送中断，请先核对群消息");
            } catch (JsonProcessingException ex) {
                return invalidResponse(channel);
            } catch (SSLException ex) {
                return failed(channel, "TLS", "钉钉 HTTPS 连接异常，请检查服务器时间、证书信任和代理配置");
            } catch (IOException ex) {
                if (unresolved(ex)) {
                    return failed(channel, "DNS", "无法解析 oapi.dingtalk.com，请检查服务器 DNS");
                }
                if (ex instanceof HttpConnectTimeoutException || ex instanceof ConnectException) {
                    if (attempt == 3) {
                        return failed(channel, "CONNECT", "无法连接钉钉，请检查服务器到 oapi.dingtalk.com 的 443 端口和代理");
                    }
                } else if (ex instanceof HttpTimeoutException) {
                    return failed(channel, "TIMEOUT", "等待钉钉响应超时，请先核对群消息，避免重复发送");
                } else {
                    return failed(channel, "IO", "与钉钉通信中断，请先核对群消息，再检查网络和代理");
                }
            } catch (RuntimeException ex) {
                return failed(channel, "TRANSPORT", "钉钉发送结果未知，请先核对群消息和服务日志");
            }
            // 仅在连接未建立或服务明确返回繁忙、限流、服务端错误时重试。
            try {
                Thread.sleep(500L * attempt);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return failed(channel, "INTERRUPTED", "发送中断，请先核对群消息");
            }
        }
        return failed(channel, "RETRY_LIMIT", "重试后发送失败");
    }

    private static Delivery invalidResponse(MetricAlertChannel channel) {
        return failed(channel, "INVALID_RESPONSE", "钉钉返回格式异常，请先核对群消息，再检查代理响应");
    }
}
