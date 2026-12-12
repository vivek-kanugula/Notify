<div align="center">

# Notify

### Multi-Tenant Event-Driven Notification Infrastructure Platform

[![Java 25](https://img.shields.io/badge/Java-25_LTS-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](#tech-stack)
[![Spring Boot 4.0.8](https://img.shields.io/badge/Spring_Boot-4.0.8-6DB33F?style=flat-square&logo=springboot&logoColor=white)](#tech-stack)
[![React 19](https://img.shields.io/badge/React-19-20232A?style=flat-square&logo=react&logoColor=61DAFB)](#tech-stack)
[![Apache Kafka 3.8](https://img.shields.io/badge/Kafka-3.8_KRaft-231F20?style=flat-square&logo=apachekafka&logoColor=white)](#system-architecture--uml-diagrams)
[![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-4169E1?style=flat-square&logo=postgresql&logoColor=white)](#database-schema-er-diagram)
[![Redis 7](https://img.shields.io/badge/Redis-7_Lua-DC382D?style=flat-square&logo=redis&logoColor=white)](#engineering-guarantees)
[![Tests Passing](https://img.shields.io/badge/Tests-1%2C304_Backend_%7C_145_Frontend-10B981?style=flat-square)](#verified-benchmarks--test-results)

*Decoupled asynchronous delivery across Email, Signed Webhooks, and Real-Time In-App SSE Streams — built with Transactional Outbox (`SKIP LOCKED`), Redis Lua token buckets, Resilience4j per-host circuit breakers, Quartz scheduling, and full Grafana/Prometheus/Loki/Tempo observability.*

</div>

---

## Table of Contents

- [What Is Notify?](#what-is-notify)
- [Why Notify?](#why-notify)
- [End-to-End Application Flow](#end-to-end-application-flow)
- [Verified Benchmarks & Test Results](#verified-benchmarks--test-results)
- [System Architecture & UML Diagrams](#system-architecture--uml-diagrams)
  - [Component Architecture](#1-component-architecture)
  - [End-to-End Request & Delivery Sequence Diagram](#2-end-to-end-request--delivery-sequence-diagram)
  - [Notification Lifecycle State Machine](#3-notification-lifecycle-state-machine)
  - [Core Delivery Domain Class Diagram](#4-core-delivery-domain-class-diagram)
  - [Database Schema ER Diagram](#5-database-schema-er-diagram)
- [Engineering Guarantees](#engineering-guarantees)
- [Observability & Console Gallery](#observability--console-gallery)
- [Tech Stack](#tech-stack)
- [Quick Start](#quick-start)
- [API Reference](#api-reference)

---

## What Is Notify?

<div align="justify">

**Notify** is a multi-tenant Notification-as-a-Service (NaaS) platform built with **Java 25**, **Spring Boot 4**, **Apache Kafka**, **PostgreSQL**, **Redis**, and **React 19**. It acts as a centralized messaging backbone for applications that need reliable, auditable multi-channel delivery without embedding gateway logic inside every microservice:

- **Three Delivery Channels:** Dispatches transactional **Emails** (via Resend API or deterministic Fake provider), **HMAC-SHA256 Signed Webhooks** (with SSRF DNS pinning), and real-time **In-App Notifications** pushed over **Server-Sent Events (SSE)**.
- **Multi-Role Web Console:** Includes a **Public Live Demo Sandbox** for instant testing, a **Tenant Developer Portal** for managing templates, scoped `ntf_` API keys, webhook secrets, and delivery timelines, and an **Admin Operations Console** for tenant governance and Dead Letter Queue (DLQ) replay.
- **Full Observability Suite:** Pre-wired OpenTelemetry instrumentation shipping metrics, structured ECS logs, and distributed traces to **Prometheus**, **Grafana**, **Loki**, and **Tempo**.

</div>

---

## Why Notify?

<div align="justify">

Sending notifications synchronously inside application request handlers creates tight coupling and cascading failures whenever downstream SMTP APIs slow down or tenant webhooks time out. Notify solves four core reliability problems:

1. **Decoupled Latency:** API callers receive an immediate `HTTP 202` acknowledgement in milliseconds rather than waiting on external HTTP/SMTP round-trips.
2. **Zero Dropped Events Across Crashes:** Persistence and queuing happen in a single ACID PostgreSQL transaction (Transactional Outbox), preventing dual-write drift if Kafka or the app restarts mid-flight.
3. **Noisy-Neighbor & Retry Isolation:** Atomic Redis Lua token buckets prevent one tenant burst from starving others, while per-host Resilience4j circuit breakers and bulkheads isolate unhealthy webhook receivers.
4. **Complete Lifecycle Visibility:** Every state transition, attempt latency, provider response snippet, and dead-letter quarantine entry is persisted and queryable for debugging and replay.

</div>

---

## End-to-End Application Flow

<div align="justify">

From initial setup through live delivery and monitoring, requests flow through six stages:

1. **Tenant Onboarding & Setup:** A tenant signs in (`POST /auth/signup` or `/auth/login`), creates a scoped API key (`POST /api/v1/keys`, stored as SHA-256 with plaintext shown once), publishes a Handlebars-style template (`POST /api/v1/templates`), and optionally registers a webhook URL with an encrypted HMAC signing secret (`PUT /api/v1/webhook-endpoint`) — or explores immediately via the unauthenticated Live Demo Sandbox.
2. **API Ingress & Guards:** A service sends `POST /api/v1/notifications` with `X-API-Key` and an optional `Idempotency-Key`. `ApiKeyAuthenticationFilter` validates credentials and key scopes, `RateLimitService` checks the tenant's Redis Lua token bucket (`429` with `Retry-After` if exceeded), and `IdempotencyService` detects duplicate keys (`202` replay or `409`/`422` conflict).
3. **Atomic Commit & Scheduling:** Inside one database transaction, `NotificationService` renders any referenced template, snapshots sender metadata, persists the `notifications` record (`QUEUED` or `SCHEDULED` when `scheduledAt` is in the future), appends to `notification_status_history`, and writes a `PENDING` row in `outbox_events`. Scheduled rows are held in PostgreSQL until clustered Quartz releases them at `scheduledAt`.
4. **Crash-Safe Outbox Relay:** `OutboxRelayService` polls pending `outbox_events` batches using `FOR UPDATE SKIP LOCKED`, publishes `DispatchEnvelope` messages keyed by `tenant_id` to 6-partition Kafka channel topics (`notify.dispatch.email.v1`, `notify.dispatch.webhook.v1`, `notify.dispatch.inapp.v1`), and marks the outbox rows `PUBLISHED`.
5. **Channel Worker Delivery & Retry/DLQ:** Dedicated virtual-thread channel consumers atomically claim rows (`PROCESSING` with optimistic `claim_seq` fencing) and invoke outbound adapters **outside** DB transactions. Success persists `DELIVERED` (and broadcasts Redis Pub/Sub hints for `/sse/inapp` real-time push). Transient failures move to `RETRYING` with exponential backoff + jitter (`RetryDueNotificationJob`); permanent or exhausted failures materialize on `notify.dlq.v1` into `dead_letter_entries` (`DLQ`) for operator inspection or one-click admin replay.
6. **End-to-End Telemetry:** W3C `traceparent` context flows from ingestion through PostgreSQL outbox columns and Kafka headers so operators can inspect live health, Grafana dashboards, Loki logs, and Tempo spans across every hop.

</div>

---

## Verified Benchmarks & Test Results

> **Full empirical evidence, hardware environment details, and raw `k6` JSON outputs are committed under [`assets/benchmarks/`](assets/benchmarks/BENCHMARK_RESULTS.md).**

![Notify Verified High-Load Performance Benchmarks](assets/benchmarks/notify-benchmark-charts.png)

### 1. Sustained `k6` High-Load Ingress & End-to-End Outbox/Kafka Drain

Measured locally on isolated `postgres:16-alpine`, `redis:7-alpine`, and `apache/kafka:3.8.0` containers (`SPRING_PROFILES_ACTIVE=local`, `NOTIFY_EMAIL_PROVIDER=fake`, Email/Webhook/In-App workers active, `NOTIFY_RESILIENCE_ENABLED=true`).

| Load Profile | Requests (`HTTP 202`) | Error Rate | Baseline `req/s` (`p95`) | Post-Fix `req/s` (`p50 / p95`) | Gain | Post-Run Drain (`PENDING=0`) | Effective E2E Delivery | Raw JSON |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| **30 VUs · 30s** | 2,818 / 2,818 (100%) | **0.00%** | 31.40 (`1,658.9 ms`) | **93.55** (`292.6 / 540.6 ms`) | **2.98x** | 36.47 s (68.64 s E2E) | 2,818 / 2,818 (**41.05 msg/s**) | [30vu JSON](assets/benchmarks/notify_k6_30vu_30s_postfix.json) |
| **120 VUs · 30s** | 6,178 / 6,178 (100%) | **0.00%** | 73.69 (`2,835.9 ms`) | **202.54** (`573.1 / 864.6 ms`) | **2.75x** | 71.82 s (104.36 s E2E) | 6,178 / 6,178 (**59.20 msg/s**) | [120vu JSON](assets/benchmarks/notify_k6_120vu_30s_postfix.json) |
| **200 VUs · 30s** | 7,420 / 7,420 (100%) | **0.00%** | 63.58 (`4,753.6 ms`) | **242.30** (`779.0 / 1,268.9 ms`) | **3.81x** | 82.01 s (114.91 s E2E) | 7,420 / 7,420 (**64.57 msg/s**) | [200vu JSON](assets/benchmarks/notify_k6_200vu_30s_postfix.json) |

<div align="justify">

- **Aggregate Reliability:** **16,416 / 16,416 (100.00%)** API requests accepted (`HTTP 202`) with **`0.00%`** errors, and **16,416 / 16,416 (100.00%)** drained end-to-end through PostgreSQL Outbox &rarr; Kafka &rarr; Worker (`PENDING = 0`). See [notify_drain_postfix.json](assets/benchmarks/notify_drain_postfix.json).

</div>

### 2. Concurrency, Rate Limiter & Test Suite Verification

| Verification Check | Observed Measured Result |
| :--- | :--- |
| **25-Thread Concurrent Idempotency Race** | 25 simultaneous `POST /api/v1/notifications` calls with the same `Idempotency-Key` produced `1` fresh `HTTP 202`, `16` replays (`Idempotent-Replay: true`), `8` in-flight conflict rejections (`HTTP 409`), and **strictly `1` row** in PostgreSQL (`0` duplicates). |
| **Redis Lua Token-Bucket Rate Limiter** | 130 rapid requests on a fresh `100 req/min` tenant resulted in **`109` accepted (`HTTP 202`)** and **`21` throttled (`HTTP 429`)** via atomic Redis Lua evaluation. |
| **Automated Test Suites** | Backend (`./mvnw test`): **1,304 passed, 0 failed, 0 skipped** (JUnit 5 + Testcontainers) · Frontend (`npm test`): **145 passed** across **42** test suites · Production Vite build clean. |

---

## System Architecture & UML Diagrams

### 1. Component Architecture

```mermaid
flowchart TD
    Client["Client Services / React 19 UI"] -->|HTTP / SSE| Security["Security Filters (JwtAuthenticationFilter & ApiKeyAuthenticationFilter)"]
    Security --> Controllers["REST Controllers (/api/v1/notifications, /templates, /keys, /webhook-endpoint, /admin)"]
    Controllers --> RateLimit["RateLimitService (Atomic Redis Lua Token Bucket)"]
    Controllers --> Idem["IdempotencyService (Redis Fast-Path + PG Unique Key + Canonical Request Hash)"]
    Controllers --> CoreSvc["NotificationService (ACID Persistence + Outbox Write)"]

    CoreSvc -->|Single DB Tx| PG[("PostgreSQL 16 (Flyway + HikariCP)")]
    RateLimit -->|Lua EVAL| Redis[("Redis 7 (Rate Limits, Idempotency, JWT Denylist, SSE Hints)")]

    OutboxRelay["OutboxRelayService (FOR UPDATE SKIP LOCKED)"] -->|Poll Pending| PG
    Quartz["NotificationSchedulerService (Clustered Quartz)"] -->|Due SCHEDULED & RETRYING| PG
    OutboxRelay -->|Publish 6-Partition| Kafka["Apache Kafka 3.8 KRaft"]

    Kafka -->|"notify.dispatch.email.v1"| EmailW["EmailDeliveryWorker"]
    Kafka -->|"notify.dispatch.webhook.v1"| WebhookW["WebhookDeliveryWorker"]
    Kafka -->|"notify.dispatch.inapp.v1"| InAppW["InAppDeliveryWorker"]
    Kafka -->|"notify.dlq.v1 & *.DLT"| DlqConsumer["DlqEventConsumer & DltRecordConsumer"]

    EmailW & WebhookW & InAppW --> Orch["DeliveryOrchestrator (Resilience4j Breaker & Bulkhead)"]
    Orch -->|EMAIL| EmailP["EmailProvider (Resend API / FakeEmailProvider)"]
    Orch -->|WEBHOOK| WebhookP["WebhookSender (HMAC-SHA256 + PinnedDnsResolver SSRF Guard)"]
    Orch -->|IN_APP| InAppP["InAppDeliveryPersistence -> Redis Pub/Sub -> /sse/inapp"]
```

---

### 2. End-to-End Request & Delivery Sequence Diagram

```mermaid
sequenceDiagram
    autonumber
    participant C as Client App
    participant F as ApiKeyAuthenticationFilter
    participant R as RateLimitService
    participant I as IdempotencyService
    participant S as NotificationService
    participant DB as PostgreSQL
    participant O as OutboxRelayService
    participant K as Kafka Broker
    participant W as DeliveryWorker
    participant P as Provider or SSE

    C->>F: POST /api/v1/notifications (X-API-Key, Idempotency-Key)
    F->>F: SHA-256 key lookup + 60s gated last_used_at tracking
    F->>R: Check tenant token bucket (EVAL Lua script)
    alt Bucket exhausted
        R-->>C: 429 TOO_MANY_REQUESTS (Retry-After)
    end
    S->>I: Acquire lock + compare canonical SHA-256 request_hash
    alt Replay with matching payload
        I-->>C: 202 Accepted (Idempotent-Replay: true, cached response)
    else In-flight race or hash mismatch
        I-->>C: 409 CONFLICT or 422 IDEMPOTENCY_CONFLICT
    end
    S->>DB: INSERT notifications (QUEUED/SCHEDULED), notification_status_history, outbox_events
    DB-->>S: Transaction committed
    S-->>C: 202 Accepted (status: QUEUED or SCHEDULED, Idempotent-Replay: false)

    loop Outbox Relay Poll
        O->>DB: SELECT ... FROM outbox_events WHERE status='PENDING' FOR UPDATE SKIP LOCKED
        O->>K: Produce DispatchEnvelope keyed by tenant_id
        O->>DB: UPDATE outbox_events SET status='PUBLISHED'
    end

    K->>W: Deliver message on virtual thread
    W->>DB: Optimistic fenced claim (QUEUED/RETRYING -> PROCESSING, increment claim_seq)
    W->>P: Execute outbound send OUTSIDE DB transaction (Resilience4j Guard)
    alt Delivery succeeds
        W->>DB: Mark DELIVERED + write delivery_attempts & notification_status_history
    else Retryable failure and attempts remain
        W->>DB: Mark RETRYING with exponential backoff and jitter
    else Permanent failure or retries exhausted
        W->>DB: Mark FAILED + emit notify.dlq.v1 outbox event -> dead_letter_entries (DLQ)
    end
```

---

### 3. Notification Lifecycle State Machine

Enforced centrally by [`NotificationStateMachine.java`](backend/src/main/java/com/notify/notification/model/NotificationStateMachine.java) with optimistic fencing (`claim_seq` & JPA `version`):

```mermaid
stateDiagram-v2
    [*] --> CREATED : Persist request
    CREATED --> QUEUED : SYSTEM (immediate dispatch)
    CREATED --> SCHEDULED : SYSTEM (future scheduledAt)
    SCHEDULED --> QUEUED : SYSTEM (Quartz trigger due)
    SCHEDULED --> CANCELLED : TENANT or SYSTEM
    QUEUED --> CANCELLED : TENANT or SYSTEM
    QUEUED --> PROCESSING : SYSTEM (worker claim)
    PROCESSING --> DELIVERED : SYSTEM (provider 2xx / stored)
    PROCESSING --> RETRYING : SYSTEM (transient error / backoff)
    PROCESSING --> FAILED : SYSTEM (permanent / max attempts)
    RETRYING --> QUEUED : SYSTEM (Quartz retry due)
    RETRYING --> PROCESSING : SYSTEM (direct claim / recovery)
    RETRYING --> CANCELLED : SYSTEM (admin tenant revocation)
    FAILED --> DLQ : SYSTEM (notify.dlq.v1 consumer)
    DLQ --> QUEUED : ADMIN (DLQ replay)
    DELIVERED --> [*]
    CANCELLED --> [*]
```

---

### 4. Core Delivery Domain Class Diagram

```mermaid
classDiagram
    class NotificationService {
        +acceptNotification(tenantId, request) NotificationAcceptanceResponse
        +cancelNotification(tenantId, notificationId)
        +reconcileAndTransition(...)
    }
    class DeliveryOrchestrator {
        -Map~Channel, DeliveryChannelAdapter~ adapters
        -ExponentialBackoffCalculator backoff
        +deliver(ClaimSnapshot) PersistableOutcome
    }
    class AbstractDeliveryWorker {
        <<abstract>>
        +processRecord(record, ack)
        #validateEnvelope(claim)
    }
    class EmailDeliveryWorker
    class WebhookDeliveryWorker
    class InAppDeliveryWorker
    class DeliveryChannelAdapter {
        <<interface>>
        +channel() Channel
        +providerName() String
        +send(ClaimSnapshot) DeliveryResult
    }
    class EmailChannelAdapter
    class WebhookChannelAdapter
    class InAppChannelAdapter
    class EmailProvider {
        <<interface>>
        +name() String
        +send(EmailSendRequest) DeliveryResult
    }
    class FakeEmailProvider
    class ResendEmailProvider

    AbstractDeliveryWorker <|-- EmailDeliveryWorker
    AbstractDeliveryWorker <|-- WebhookDeliveryWorker
    AbstractDeliveryWorker <|-- InAppDeliveryWorker
    AbstractDeliveryWorker --> DeliveryOrchestrator
    DeliveryOrchestrator --> DeliveryChannelAdapter
    DeliveryChannelAdapter <|.. EmailChannelAdapter
    DeliveryChannelAdapter <|.. WebhookChannelAdapter
    DeliveryChannelAdapter <|.. InAppChannelAdapter
    EmailChannelAdapter --> EmailProvider
    EmailProvider <|.. FakeEmailProvider
    EmailProvider <|.. ResendEmailProvider
    NotificationService --> DeliveryOrchestrator : decoupled via Outbox + Kafka
```

---

### 5. Database Schema ER Diagram

Key entities managed via Flyway migrations ([`V1__init.sql`](backend/src/main/resources/db/migration/V1__init.sql) through `V10`):

```mermaid
erDiagram
    tenants ||--o{ tenant_users : "has owners"
    tenants ||--o{ api_keys : "issues"
    tenants ||--o| webhook_endpoints : "configures"
    tenants ||--o{ templates : "owns"
    templates ||--o{ template_versions : "versions"
    tenants ||--o{ notifications : "dispatches"
    template_versions ||--o{ notifications : "renders"
    notifications ||--o{ notification_status_history : "audits"
    notifications ||--o{ delivery_attempts : "tracks cycle"
    notifications ||--o| dead_letter_entries : "dead-letters"
    notifications ||--o| inapp_messages : "delivers in-app"
    tenants ||--o{ outbox_events : "publishes outbox"
```

---

## Engineering Guarantees

| Mechanism | How It Works in Notify |
| :--- | :--- |
| **Tenant Isolation & Dual Auth** | JWT (RS/HS256 signed access tokens + Redis denylist + refresh token family rotation) for console users/admins; `SHA-256` hashed scoped `X-API-Key` credentials for machine callers. Zero cross-tenant leakage. |
| **Distributed Rate Limiting** | Atomic Redis Lua token buckets (`rl:{tenantId}` + IP auth throttling) evaluate refill + consumption in a single round-trip with deterministic `Retry-After` responses. |
| **Outbox + Kafka Partitioning** | `OutboxRelayService` drains `PENDING` rows with `FOR UPDATE SKIP LOCKED` to 6-partition channel topics (`notify.dispatch.email.v1`, `notify.dispatch.webhook.v1`, `notify.dispatch.inapp.v1`) keyed by `tenant_id`. |
| **Resilience4j Protection** | Per-host webhook circuit breakers (LRU bounded registry, max 256 hosts, 30m expiry), channel bulkheads (default `3` concurrent calls per channel), and bounded provider connect/read/DNS timeouts (`PinnedDnsResolver`). |
| **Signed Webhooks & SSRF Guard** | Outbound webhooks include HMAC-SHA256 signatures, sequence headers, AES-GCM encrypted secrets at rest (`webhook_endpoints.signing_secret_enc`), and private-IP SSRF rejection (`IpRangePolicy`). |
| **Stuck Processing Reaper & DLQ** | `StuckProcessingReaperScheduler` safely recovers abandoned `PROCESSING` rows past `stuck-after` (`10m` default), while `DlqEventConsumer` + `DltRecordConsumer` materialize failed messages and transport quarantines cleanly. |
| **OpenTelemetry Three Pillars** | Every HTTP request propagates W3C `traceparent` across PostgreSQL outbox rows and Kafka headers, emitting Micrometer Prometheus metrics, ECS JSON logs to **Loki** via **Alloy**, and distributed traces to **Tempo**. |

---

## Observability & Console Gallery

<div align="justify">

Notify ships with a full React 19 UI (Public Live Demo Inbox, Tenant Developer Portal, and Operator Admin Console) alongside pre-provisioned **Grafana**, **Prometheus**, **Loki**, **Tempo**, and **Grafana Alloy** dashboards.

</div>

| Landing & Live Demo Experience | Live Tenant Console & Notifications Explorer |
| :---: | :---: |
| ![Landing Hero](assets/screenshots/01-landing-hero.png) | ![Tenant Dashboard](assets/screenshots/03-tenant-dashboard.png) |
| ![Live Demo Inbox](assets/screenshots/02-demo-inbox.png) | ![Notifications Explorer](assets/screenshots/04-notifications-explorer.png) |

| Templates & API Key Rotation | Admin Operations & Dead Letter Workbench |
| :---: | :---: |
| ![Templates Manager](assets/screenshots/05-templates-manager.png) | ![Admin Tenants Overview](assets/screenshots/07-admin-overview.png) |
| ![API Keys Management](assets/screenshots/06-api-keys-management.png) | ![Admin System Health](assets/screenshots/08-admin-system-health.png) |
| **DLQ Inspection & Replay** | **Grafana Overview Dashboard** |
| ![Admin DLQ Workbench](assets/screenshots/09-admin-dlq-workbench.png) | ![Grafana Overview](assets/screenshots/10-grafana-overview.png) |

| Grafana Delivery & Provider Latency | Grafana JVM, Hikari & Kafka Outbox |
| :---: | :---: |
| ![Grafana Delivery](assets/screenshots/11-grafana-delivery.png) | ![Grafana System Health](assets/screenshots/12-grafana-system-health.png) |
| **Kafka & Outbox Transport Backlog** | |
| ![Grafana Kafka Transport](assets/screenshots/13-grafana-kafka-transport.png) | |

---

## Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Backend Runtime** | Java 25 LTS (Virtual Threads) · Spring Boot 4.0.8 · Spring Security · Spring Data JPA / Hibernate · Flyway |
| **Messaging & Scheduling** | Apache Kafka 3.8 (KRaft) · Transactional Outbox (`SKIP LOCKED`) · Clustered Quartz Scheduler · Resilience4j 2.3.0 |
| **Datastores** | PostgreSQL 16 (Flyway `V1`–`V10`) · Redis 7 (Lua Token Bucket, Idempotency Cache, JWT Denylist, SSE Pub/Sub) |
| **Frontend SPA** | React 19 · TypeScript 5.7 · Vite 6 · SSE Real-Time EventSource Client |
| **Observability** | OpenTelemetry Collector · Prometheus · Grafana 11 · Loki · Tempo · Grafana Alloy |
| **Verification** | JUnit 5 · Mockito · Testcontainers · Playwright · Grafana k6 |

---

## Quick Start

### Option A: Full Stack via Docker Compose (Recommended)

```bash
# 1. Start core stack, backend API, and React UI
docker compose -f infra/docker-compose.yml --profile app up -d

# 2. (Optional) Add Grafana, Prometheus, Loki, Tempo, and Alloy observability stack
docker compose -f infra/docker-compose.yml --profile app --profile obs up -d
```

- **Frontend Console & Live Demo:** `http://localhost:5173`
- **Backend REST API:** `http://localhost:8080`
- **Grafana Dashboards:** `http://localhost:3000/grafana/`
- **Prometheus Metrics:** `http://localhost:9090`

### Option B: Local Development (Core Infra in Docker + Native Backend/Frontend)

```powershell
# 1. Start Postgres, Redis, and Kafka only
docker compose -f infra/docker-compose.yml --profile core up -d

# 2. Run Spring Boot 4 backend (local profile seeds acme/globex demo tenants & fake email provider)
cd backend
.\mvnw.cmd spring-boot:run -D"spring-boot.run.profiles=local"

# 3. In a new terminal, start the React 19 UI
cd frontend
npm install
npm run dev
```

---

## API Reference

| Method | Endpoint | Auth | Purpose |
| :--- | :--- | :--- | :--- |
| `POST` | `/auth/signup` · `/auth/login` | Public | Register or authenticate tenant owner (JWT + refresh cookie) |
| `GET` / `POST` | `/api/v1/keys` | Tenant JWT | List or create scoped API keys (`POST` returns plaintext key once) |
| `POST` | `/api/v1/keys/{id}/rotate` | Tenant JWT | Rotate key with configurable overlap grace period |
| `POST` | `/api/v1/notifications` | `X-API-Key` | Enqueue `EMAIL`, `WEBHOOK`, or `IN_APP` notification (`HTTP 202`) |
| `GET` | `/api/v1/notifications/{id}` | `X-API-Key` / JWT | Inspect live notification state & embedded delivery attempts |
| `GET` | `/api/v1/notifications/{id}/history` | `X-API-Key` / JWT | View immutable state transition audit trail |
| `POST` | `/api/v1/notifications/{id}/cancel` | `X-API-Key` / JWT | Cancel a `SCHEDULED` or `QUEUED` notification |
| `POST` / `GET` | `/api/v1/templates` | Tenant JWT | Manage versioned `TEXT` / `HTML` Handlebars-style templates |
| `PUT` / `POST` | `/api/v1/webhook-endpoint` · `/test` | Tenant JWT | Configure tenant webhook URL, test ping, or rotate HMAC secret |
| `POST` / `GET` | `/api/v1/inapp/stream-tokens` · `/sse/inapp` | `X-API-Key` / Token | Mint short-lived stream token & open real-time SSE message stream |
| `GET` / `POST` | `/api/v1/admin/dlq` · `/{id}/replay` | Admin JWT | Inspect Dead Letter Queue entries, attempts & trigger admin replay |

### Example Request (`POST /api/v1/notifications`)

```bash
curl -X POST http://localhost:8080/api/v1/notifications \
  -H "Content-Type: application/json" \
  -H "X-API-Key: ntf_your_generated_api_key" \
  -H "Idempotency-Key: order-9482-confirmed" \
  -d '{
    "channel": "EMAIL",
    "recipient": "customer@example.com",
    "subject": "Order #9482 Confirmed",
    "body": "Your order has been queued for dispatch.",
    "scheduledAt": "2026-12-15T10:30:00Z"
  }'
```

```json
{
  "id": "a4e3d8b2-9f41-4c2b-9a18-7d894f610012",
  "status": "QUEUED",
  "channel": "EMAIL",
  "createdAt": "2026-12-12T04:15:22.104Z"
}
```
*(When `scheduledAt` is in the future, `status` is returned as `"SCHEDULED"` and picked up by Quartz at the scheduled instant.)*

---

## Author

Built by **Vivek Kanugula** — [GitHub](https://github.com/vivek-kanugula) · [LinkedIn](https://linkedin.com/in/vivek-kanugula) · [Portfolio](https://portfolio.vivekstack.dev)

Distributed under the **MIT License**. See [LICENSE](LICENSE) for details.
