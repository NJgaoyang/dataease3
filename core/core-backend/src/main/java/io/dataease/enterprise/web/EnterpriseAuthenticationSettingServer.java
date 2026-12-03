package io.dataease.enterprise.web;

import io.dataease.api.xpack.settings.vo.XpackAuthenticationStatusVO;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** Compatibility status consumed by the original community login page. */
@RestController("authenticationServer")
@RequestMapping("/setting/authentication")
public class EnterpriseAuthenticationSettingServer {
    @GetMapping("/status")
    public List<XpackAuthenticationStatusVO> status(){return List.of();}
}
