package com.notify.demo.seed;

import com.notify.tenant.entity.TenantEntity;
import com.notify.tenant.repository.TenantRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class DemoSeedService {

    private static final Logger log = LoggerFactory.getLogger(DemoSeedService.class);
    private static final String ACME = "acme";
    private static final int NOTIFICATIONS_PER_TENANT = 25;

    private static final List<String> STATUS_SPREAD = List.of(
            "DELIVERED", "DELIVERED", "DELIVERED", "DELIVERED", "DELIVERED",
            "FAILED", "CANCELLED", "QUEUED", "RETRYING", "DLQ");
    private static final List<String> CHANNELS = List.of("EMAIL", "WEBHOOK", "IN_APP");

    private final JdbcTemplate jdbc;
    private final TenantRepository tenantRepository;
    private final Clock clock;
    private final PasswordEncoder passwordEncoder;

    @Autowired
    public DemoSeedService(JdbcTemplate jdbc, TenantRepository tenantRepository,
                           Clock clock, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.tenantRepository = tenantRepository;
        this.clock = clock;
        this.passwordEncoder = passwordEncoder;
    }

    public DemoSeedService(JdbcTemplate jdbc, TenantRepository tenantRepository, Clock clock) {
        this(jdbc, tenantRepository, clock, null);
    }

    @Transactional
    public Map<String, Object> seedDemoTenant() {
        // 1. Locate tenant for demo@gmail.com or fallback to demo-workspace / acme
        UUID tenantId;
        String tenantSlug;
        var existingUser = jdbc.query(
                "SELECT tenant_id FROM tenant_users WHERE lower(email) = 'demo@gmail.com'",
                (rs, rowNum) -> (UUID) rs.getObject("tenant_id")
        );

        if (!existingUser.isEmpty()) {
            tenantId = existingUser.get(0);
            tenantSlug = tenantRepository.findById(tenantId)
                    .map(TenantEntity::getSlug)
                    .orElse("demo-workspace");
        } else {
            TenantEntity tenant = tenantRepository.findBySlug("demo-workspace")
                    .or(() -> tenantRepository.findBySlug(ACME))
                    .orElseGet(() -> tenantRepository.save(new TenantEntity("Demo Workspace", "demo-workspace")));
            tenantId = tenant.getId();
            tenantSlug = tenant.getSlug();

            String hash = passwordEncoder != null
                    ? passwordEncoder.encode("DemoTenant2026!")
                    : "$2a$12$e8k4Vv5gX9T61p0u3e5sHeO1f0Vq8w3m7yK2r9t4w8x1z5v6p7q8r";
            jdbc.update("""
                    INSERT INTO tenant_users (id, tenant_id, email, password_hash, role, email_verified, created_at, updated_at)
                    VALUES (?, ?, 'demo@gmail.com', ?, 'TENANT_OWNER', true, now(), now())
                    """, UUID.randomUUID(), tenantId, hash);
        }

        // 2. Seed diverse templates
        seedTemplate(tenantId, "welcome-email", "EMAIL",
                "Welcome to {{company}}", "Hello {{name}}, welcome aboard.");
        seedTemplate(tenantId, "order-shipped", "EMAIL",
                "Your order {{orderId}} has shipped", "Hi {{name}}, your order is on its way via {{carrier}}.");
        seedTemplate(tenantId, "security-alert", "IN_APP",
                "Security Login Detected", "A login from IP {{ipAddress}} occurred at {{time}}.");
        seedTemplate(tenantId, "payment-webhook", "WEBHOOK",
                "Webhook: payment.succeeded", "{\"event\":\"payment.succeeded\",\"amount\":{{amount}},\"currency\":\"USD\"}");

        // 3. Seed notifications across statuses and channels
        int dlqCount = 0;
        int deliveredCount = 0;
        int failedCount = 0;

        for (int i = 0; i < NOTIFICATIONS_PER_TENANT; i++) {
            String status = STATUS_SPREAD.get(i % STATUS_SPREAD.size());
            String channel = CHANNELS.get(i % CHANNELS.size());
            UUID notificationId = seedNotification(tenantId, tenantSlug, status, channel, i);

            if ("DLQ".equals(status)) {
                seedDeadLetterEntry(tenantId, notificationId, channel, i);
                dlqCount++;
            } else if ("DELIVERED".equals(status)) {
                deliveredCount++;
            } else if ("FAILED".equals(status)) {
                failedCount++;
            }
        }

        log.info("DemoSeedService: successfully seeded tenant {} (id={}) with {} notifications (DLQ: {}, Delivered: {}, Failed: {})",
                tenantSlug, tenantId, NOTIFICATIONS_PER_TENANT, dlqCount, deliveredCount, failedCount);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "SUCCESS");
        result.put("tenantId", tenantId);
        result.put("tenantSlug", tenantSlug);
        result.put("totalNotifications", NOTIFICATIONS_PER_TENANT);
        result.put("dlqCount", dlqCount);
        result.put("deliveredCount", deliveredCount);
        result.put("failedCount", failedCount);
        return result;
    }

    public UUID seedTemplate(UUID tenantId, String name, String channel, String subject, String body) {
        var existing = jdbc.query(
                "SELECT id FROM templates WHERE tenant_id = ? AND lower(name) = lower(?) AND deleted_at IS NULL",
                (rs, rowNum) -> (UUID) rs.getObject("id"),
                tenantId, name);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }

        UUID templateId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO templates (id, tenant_id, name, channel, description)
                VALUES (?, ?, ?, ?, ?)
                """, templateId, tenantId, name, channel, "Demo template " + name);
        jdbc.update("""
                INSERT INTO template_versions (tenant_id, template_id, version_number, status, subject,
                    body, content_type)
                VALUES (?, ?, 1, 'PUBLISHED', ?, ?, 'TEXT')
                """, tenantId, templateId, subject, body);
        return templateId;
    }

    public UUID seedNotification(UUID tenantId, String slug, String status, String channel, int index) {
        UUID id = UUID.randomUUID();
        Instant createdAt = clock.instant().minus(Duration.ofHours(index));
        boolean terminal = List.of("DELIVERED", "FAILED", "CANCELLED", "DLQ").contains(status);
        Timestamp completedAt = terminal
                ? Timestamp.from(createdAt.plus(Duration.ofSeconds(2)))
                : null;

        String recipient = "IN_APP".equals(channel)
                ? "demo-user-" + (index % 5)
                : ("WEBHOOK".equals(channel) ? "https://httpbin.org/post" : "user" + index + "@example.com");

        jdbc.update("""
                INSERT INTO notifications (id, tenant_id, channel, status, recipient, subject, body, sender,
                    dispatch_generation, delivery_cycle, attempt_count, max_attempts, deferral_count,
                    provider, last_error_code, completed_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'notifications@example.com',
                    1, 1, ?, 5, 0, ?, ?, ?, ?, ?)
                """,
                id, tenantId, channel, status,
                recipient,
                "Demo notification " + index + " for " + slug,
                "This is seeded demo content across multiple channels and lifecycle states.",
                "DELIVERED".equals(status) ? 1 : 5,
                "DELIVERED".equals(status) ? ("IN_APP".equals(channel) ? "inapp" : "fake") : null,
                "FAILED".equals(status) || "DLQ".equals(status) ? "PROVIDER_UNAVAILABLE" : null,
                completedAt,
                Timestamp.from(createdAt),
                Timestamp.from(createdAt));
        return id;
    }

    public void seedDeadLetterEntry(UUID tenantId, UUID notificationId, String channel, int index) {
        Instant now = clock.instant().minus(Duration.ofHours(index));
        String snapshot = """
                {"notificationId":"%s","tenantId":"%s","channel":"%s","reason":"MAX_RETRIES_EXCEEDED","lastErrorCode":"PROVIDER_UNAVAILABLE","attemptCount":5}
                """.formatted(notificationId, tenantId, channel).trim();

        jdbc.update("""
                INSERT INTO dead_letter_entries (id, tenant_id, notification_id, channel, reason, last_error_code,
                    attempt_count, payload_snapshot, status, replay_count, created_at, updated_at)
                VALUES (gen_random_uuid(), ?, ?, ?, 'MAX_RETRIES_EXCEEDED', 'PROVIDER_UNAVAILABLE',
                    5, ?::jsonb, 'OPEN', 0, ?, ?)
                ON CONFLICT (notification_id) DO NOTHING
                """, tenantId, notificationId, channel, snapshot, Timestamp.from(now), Timestamp.from(now));

        jdbc.update("""
                INSERT INTO notification_status_history (tenant_id, notification_id, from_status, to_status,
                    reason, actor, occurred_at)
                VALUES (?, ?, 'FAILED', 'DLQ', 'Exhausted retry budget (5/5)', 'SYSTEM', ?)
                """, tenantId, notificationId, Timestamp.from(now));
    }
}
