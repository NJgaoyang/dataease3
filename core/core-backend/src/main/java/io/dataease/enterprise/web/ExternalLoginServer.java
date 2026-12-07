package io.dataease.enterprise.web;

import io.dataease.enterprise.service.ExternalLoginService;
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
    @PostMapping("/url")
    public ExternalLoginService.UrlResult url(@RequestHeader(value="X-DE-SSO-App-Id",required=false) String app,
            @RequestBody ExternalLoginService.SignedRequest body,HttpServletRequest request,HttpServletResponse response){
        noStore(response);
        return service.url(app,body,request);
    }
    public record ExchangeRequest(String ticket) {}
    @PostMapping("/exchange")
    public ExternalLoginService.ExchangeResult exchange(@RequestBody ExchangeRequest body,HttpServletRequest request,HttpServletResponse response){
        noStore(response);
        return service.exchange(body.ticket(),request);
    }
    private static void noStore(HttpServletResponse response){
        response.setHeader("Cache-Control","no-store");
        response.setHeader("Pragma","no-cache");
        response.setHeader("Referrer-Policy","no-referrer");
    }
}
