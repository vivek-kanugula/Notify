package com.notify.admin.controller;

import com.notify.admin.security.AdminSecurityUtils;
import com.notify.demo.seed.DemoSeedService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Platform administrator endpoint for seeding realistic demo tenant data.
 * Protected by Order(1) admin security chain + method security (ROLE_PLATFORM_ADMIN).
 */
@RestController
@RequestMapping("/api/v1/admin/demo")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class AdminSeedController {

    private final DemoSeedService demoSeedService;

    public AdminSeedController(DemoSeedService demoSeedService) {
        this.demoSeedService = demoSeedService;
    }

    @PostMapping("/seed")
    public ResponseEntity<Map<String, Object>> seedDemo(Authentication authentication) {
        AdminSecurityUtils.requireAdminPrincipal(authentication);
        Map<String, Object> result = demoSeedService.seedDemoTenant();
        return ResponseEntity.ok(result);
    }
}
