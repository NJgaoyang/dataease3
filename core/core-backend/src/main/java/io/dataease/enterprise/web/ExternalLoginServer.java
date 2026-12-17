package io.dataease.enterprise.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonIncludeProperties;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.dataease.enterprise.service.ExternalLoginService;
import io.dataease.result.ResultCode;
import io.dataease.result.ResultMessage;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/tpa/wechat-mini-app")
public class ExternalLoginServer {
    private final ExternalLoginService service;
    public ExternalLoginServer(ExternalLoginService service){this.service=service;}
    @PostMapping("/token")
    public ExternalLoginService.TokenResult token(@RequestHeader(value="X-DE-SSO-App-Id",required=false) String app,
            @RequestBody ExternalLoginService.SignedRequest body,HttpServletRequest request,HttpServletResponse response){
        noStore(response);
        return service.token(app,body,request);
    }

    // Keep ResultMessage handling inside DataEase, exposing only the mini-program fields on the wire.
    @JsonIncludeProperties({"success", "data", "message"})
    @JsonPropertyOrder({"success", "data", "message"})
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static final class UrlResponse extends ResultMessage {
        UrlResponse(Integer code, String url, String message) {
            super(code, message);
            setData(url);
        }

        public boolean isSuccess() {
            return ResultCode.SUCCESS.code().equals(getCode()) && getData() != null;
        }

        public String getMessage() {
            return getMsg();
        }
    }

    @PostMapping("/url")
    public UrlResponse url(@RequestHeader(value = "X-DE-SSO-App-Id", required = false) String app,
                           @RequestBody ExternalLoginService.SignedRequest body,
                           HttpServletRequest request, HttpServletResponse response) {
        noStore(response);
        var result = service.url(app, body, request);
        return new UrlResponse(ResultCode.SUCCESS.code(), result.url(), "");
    }

    public record ExchangeRequest(String ticket) {}
    @PostMapping("/exchange")
    public ExternalLoginService.ExchangeResult exchange(@RequestBody ExchangeRequest body,HttpServletRequest request,HttpServletResponse response){
        noStore(response);
        return service.exchange(body.ticket(),request);
    }

    static void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        response.setHeader("Referrer-Policy", "no-referrer");
    }
}
