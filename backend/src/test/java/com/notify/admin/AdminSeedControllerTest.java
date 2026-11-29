package com.notify.admin;

import com.notify.admin.controller.AdminSeedController;
import com.notify.common.error.GlobalExceptionHandler;
import com.notify.demo.seed.DemoSeedService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminSeedControllerTest {

    private DemoSeedService demoSeedService;
    private MockMvc mockMvc;
    private UsernamePasswordAuthenticationToken adminAuth;

    @BeforeEach
    void setUp() {
        demoSeedService = mock(DemoSeedService.class);
        AdminSeedController controller = new AdminSeedController(demoSeedService);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        adminAuth = new UsernamePasswordAuthenticationToken(
                Map.of("aud", "notify-admin", "sub", UUID.randomUUID().toString()),
                null
        );
    }

    @Test
    @DisplayName("rejects unauthenticated requests or invalid principal without admin audience")
    void rejectsInvalidPrincipal() throws Exception {
        UsernamePasswordAuthenticationToken nonAdminAuth = new UsernamePasswordAuthenticationToken(
                Map.of("aud", "notify-tenant", "sub", UUID.randomUUID().toString()),
                null
        );

        mockMvc.perform(post("/api/v1/admin/demo/seed").principal(nonAdminAuth))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("admin can seed demo tenant with notifications, templates and DLQ entries")
    void adminCanSeedDemo() throws Exception {
        UUID tenantId = UUID.randomUUID();
        when(demoSeedService.seedDemoTenant()).thenReturn(Map.of(
                "status", "SUCCESS",
                "tenantId", tenantId.toString(),
                "tenantSlug", "acme",
                "totalNotifications", 25,
                "dlqCount", 3,
                "deliveredCount", 13,
                "failedCount", 3
        ));

        mockMvc.perform(post("/api/v1/admin/demo/seed").principal(adminAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.totalNotifications").value(25))
                .andExpect(jsonPath("$.dlqCount").value(3))
                .andExpect(jsonPath("$.tenantSlug").value("acme"));

        verify(demoSeedService).seedDemoTenant();
    }
}
