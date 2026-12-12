package com.notify.notification.service;

import com.notify.apikey.cache.ApiKeyStatusCacheService;
import com.notify.apikey.cache.CachedApiKey;
import com.notify.apikey.security.ApiKeyAuthenticationFilter;
import com.notify.apikey.service.ApiKeyService;
import com.notify.common.config.MailProperties;
import com.notify.common.model.Channel;
import com.notify.common.model.Role;
import com.notify.common.model.TenantStatus;
import com.notify.idempotency.service.IdempotencyService;
import com.notify.notification.dto.CreateNotificationRequest;
import com.notify.notification.entity.NotificationEntity;
import com.notify.notification.model.NotificationTransitioner;
import com.notify.notification.repository.NotificationRepository;
import com.notify.notification.repository.NotificationStatusHistoryRepository;
import com.notify.outbox.repository.OutboxEventRepository;
import com.notify.ratelimit.service.RateLimitService;
import com.notify.template.service.TemplateService;
import com.notify.tenant.entity.TenantEntity;
import com.notify.tenant.entity.TenantUserEntity;
import com.notify.tenant.repository.TenantRepository;
import com.notify.tenant.repository.TenantUserRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationHotPathUnitTest {

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    @AfterEach
    void clearContexts() {
        RateLimitService.clearTenantRateLimit();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("acceptNotification performs a single TenantRepository lookup and caches tenant owner replyTo lookup")
    void acceptNotification_deduplicatesTenantLookupAndCachesOwnerReplyTo() {
        NotificationRepository notificationRepo = mock(NotificationRepository.class);
        NotificationStatusHistoryRepository historyRepo = mock(NotificationStatusHistoryRepository.class);
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        TenantRepository tenantRepo = mock(TenantRepository.class);
        TemplateService templateService = mock(TemplateService.class);
        IdempotencyService idempotencyService = mock(IdempotencyService.class);
        NotificationTransitioner transitioner = mock(NotificationTransitioner.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        TenantUserRepository tenantUserRepo = mock(TenantUserRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        MutableClock clock = new MutableClock(Instant.parse("2026-12-11T10:00:00Z"));
        RateLimitService rateLimitService = new RateLimitService(tenantRepo, null, clock);
        NotificationService service = new NotificationService(
                notificationRepo,
                historyRepo,
                outboxRepo,
                tenantRepo,
                templateService,
                idempotencyService,
                rateLimitService,
                transitioner,
                publisher,
                clock,
                txManager,
                null,
                new MailProperties("noreply@notify.local"),
                null,
                tenantUserRepo
        );

        UUID tenantId = UUID.randomUUID();
        TenantEntity tenant = new TenantEntity("Acme", "acme");
        tenant.setId(tenantId);
        tenant.setStatus(TenantStatus.ACTIVE);
        tenant.setRateLimitPerMinute(500);
        when(tenantRepo.findById(tenantId)).thenReturn(Optional.of(tenant));

        TenantUserEntity owner = new TenantUserEntity();
        owner.setTenantId(tenantId);
        owner.setEmail("owner@acme.test");
        owner.setRole(Role.TENANT_OWNER);
        when(tenantUserRepo.findFirstByTenantIdAndRole(tenantId, Role.TENANT_OWNER))
                .thenReturn(Optional.of(owner));

        List<NotificationEntity> savedEntities = new ArrayList<>();
        when(notificationRepo.save(any(NotificationEntity.class))).thenAnswer(inv -> {
            NotificationEntity entity = inv.getArgument(0);
            if (entity.getId() == null) {
                entity.setId(UUID.randomUUID());
            }
            savedEntities.add(entity);
            return entity;
        });
        when(historyRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(outboxRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CreateNotificationRequest emailReq = new CreateNotificationRequest(
                Channel.EMAIL, "to@example.com", "Hello", "Body", null, null, null, null, null, null
        );

        service.acceptNotification(tenantId, emailReq, null);
        service.acceptNotification(tenantId, emailReq, null);
        service.acceptNotification(tenantId, emailReq, null);

        // 3 requests -> only 3 tenant lookups total (1 per request, not 2), and 1 owner lookup total.
        verify(tenantRepo, times(3)).findById(tenantId);
        verify(tenantUserRepo, times(1)).findFirstByTenantIdAndRole(tenantId, Role.TENANT_OWNER);
        assertThat(savedEntities).hasSize(3);
        assertThat(savedEntities).allSatisfy(e -> assertThat(e.getMetadata()).contains("owner@acme.test"));

        // Advancing past the 60s TTL refreshes owner email lookup.
        clock.advanceSeconds(65);
        service.acceptNotification(tenantId, emailReq, null);
        verify(tenantUserRepo, times(2)).findFirstByTenantIdAndRole(tenantId, Role.TENANT_OWNER);
    }

    @Test
    @DisplayName("ApiKeyAuthenticationFilter throttles last-used DB updates to once per 60s per key")
    void apiKeyFilter_throttlesLastUsedInMemoryWithinWindow() throws Exception {
        ApiKeyStatusCacheService cacheService = mock(ApiKeyStatusCacheService.class);
        ApiKeyService apiKeyService = mock(ApiKeyService.class);
        MutableClock clock = new MutableClock(Instant.parse("2026-12-11T10:00:00Z"));
        ApiKeyAuthenticationFilter filter = new ApiKeyAuthenticationFilter(cacheService, apiKeyService, clock);

        UUID keyId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        CachedApiKey cachedKey = new CachedApiKey(
                keyId, tenantId, "ACTIVE", List.of("notifications:send"), null
        );
        when(cacheService.getApiKey(any())).thenReturn(Optional.of(cachedKey));
        when(cacheService.getTenantStatus(tenantId)).thenReturn(Optional.of(TenantStatus.ACTIVE));

        FilterChain chain = mock(FilterChain.class);
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/notifications");
            req.addHeader("X-API-Key", "ntf_test_key_value");
            req.setRemoteAddr("127.0.0.1");
            filter.doFilter(req, new MockHttpServletResponse(), chain);
            clock.advanceSeconds(5);
        }

        verify(apiKeyService, times(1)).recordLastUsed(eq(keyId), eq("127.0.0.1"));

        clock.advanceSeconds(61);
        MockHttpServletRequest laterReq = new MockHttpServletRequest("POST", "/api/v1/notifications");
        laterReq.addHeader("X-API-Key", "ntf_test_key_value");
        laterReq.setRemoteAddr("127.0.0.1");
        filter.doFilter(laterReq, new MockHttpServletResponse(), chain);

        verify(apiKeyService, times(2)).recordLastUsed(eq(keyId), eq("127.0.0.1"));
    }
}
