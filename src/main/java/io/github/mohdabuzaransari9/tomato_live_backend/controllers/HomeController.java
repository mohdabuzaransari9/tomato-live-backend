package io.github.mohdabuzaransari9.tomato_live_backend.controllers;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class HomeController {

    @GetMapping("/")
    public Map<String, Object> home() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("service", "Tomato Live");
        info.put("status", "UP");
        info.put("docs", "/docs");
        info.put("health", "/actuator/health");
        return info;
    }
}
