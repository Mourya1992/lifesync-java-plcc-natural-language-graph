package com.lifesync.poc.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@ConditionalOnProperty(name="lifesync.access.enabled", havingValue="true")
public class SignInController {
    @GetMapping("/sign-in")
    public String page() {
        return "sign-in";
    }
}
