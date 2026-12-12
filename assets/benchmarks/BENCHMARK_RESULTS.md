# Notify — Verified High-Load Performance & Reliability Benchmarks

> **All metrics below are directly measured from isolated `k6` load runs, PostgreSQL outbox drain verification, concurrency race tests, and Redis Lua token-bucket checks (zero estimates or synthetic screenshots).**

![Notify Verified High-Load Performance Benchmarks](notify-benchmark-charts.png)

---

## 1. Test Environment & Isolation

| Component | Configuration |
| :--- | :--- |
| **Host Hardware** | Windows x64 · 11th Gen Intel Core i5-11320H (4 cores / 8 threads) · 15.75 GB RAM |
| **Runtime** | Java 25.0.4 LTS (`notify-backend-0.0.1-SNAPSHOT.jar`, `SPRING_PROFILES_ACTIVE=local`) |
| **Isolated Datastores** | `postgres:16-alpine` (isolated port) · `redis:7-alpine` · `apache/kafka:3.8.0` (KRaft single broker, 3 partitions) |
| **Workers & Resilience** | Email, Webhook & In-App consumers active · `NOTIFY_EMAIL_PROVIDER=fake` · `NOTIFY_RESILIENCE_ENABLED=true` · 100% OTLP sampling |
| **Load Generator** | `grafana/k6:latest` against `POST /api/v1/notifications` with unique `Idempotency-Key` per request and benchmark tenant `rate_limit_per_minute = 500000` |

---

## 2. Before vs. After Optimization Summary (`k6` + Outbox/Kafka Drain)

Hot-path fixes applied and measured under identical isolated hardware and container topology:
- **60-second in-process API key `last_used_at` throttle** in `ApiKeyAuthenticationFilter` (eliminates a synchronous PostgreSQL write on every API request).
- **Scoped tenant rate-limit lookup reuse** across `NotificationService` & `RateLimitService` (removes redundant per-request tenant DB round-trips).
- **Cached owner `replyTo` resolution** outside the acceptance write transaction.
- **Hibernate/Hikari tuning**: `spring.jpa.open-in-view: false`, JDBC batching (`hibernate.jdbc.batch_size: 20`, ordered inserts/updates), configurable Hikari pool (`30` in `local` profile; conservative `10` default preserved), and `notify.outbox.batch-size: 50` / `relay-interval-ms: 100` in `local`.

| Load Profile | Baseline `req/s` (`HTTP 202`) | Post-Fix `req/s` (`HTTP 202`) | Throughput Gain | Baseline `p50` / `p95` | Post-Fix `p50` / `p95` | Error Rate | Post-Fix Outbox Drain (`PENDING=0`) | Effective E2E Delivery (`DELIVERED`) | Raw Evidence |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---|
| **30 VUs · 30s** | 31.40 (`959`) | **93.55** (`2,818`) | **2.98x** | 864.0 / 1,658.9 ms | **292.6 / 540.6 ms** | **0.00%** | 36.47 s (68.64 s total) | 2,818 / 2,818 (**41.05 msg/s**) | [30vu JSON](notify_k6_30vu_30s_postfix.json) |
| **120 VUs · 30s** | 73.69 (`2,273`) | **202.54** (`6,178`) | **2.75x** | 1,403.4 / 2,835.9 ms | **573.1 / 864.6 ms** | **0.00%** | 71.82 s (104.36 s total) | 6,178 / 6,178 (**59.20 msg/s**) | [120vu JSON](notify_k6_120vu_30s_postfix.json) |
| **200 VUs · 30s** | 63.58 (`2,142`) | **242.30** (`7,420`) | **3.81x** | 2,896.0 / 4,753.6 ms | **779.0 / 1,268.9 ms** | **0.00%** | 82.01 s (114.91 s total) | 7,420 / 7,420 (**64.57 msg/s**) | [200vu JSON](notify_k6_200vu_30s_postfix.json) |

- **Aggregate Post-Fix Acceptance & Durability:** **16,416 / 16,416 (100.00%)** requests accepted (`HTTP 202 QUEUED`) with `0.00%` HTTP failures, and **16,416 / 16,416 (100.00%)** drained end-to-end through `outbox_events -> Apache Kafka -> Worker -> DELIVERED` (`PENDING = 0`, zero dropped messages). See [notify_drain_postfix.json](notify_drain_postfix.json).
- **Sustained Peak Single-Node Throughput:** **242.30 req/s** at 200 VUs (`p99 = 1,522.37 ms`, `max = 2,425.70 ms`), eliminating the baseline 200-VU saturation knee (`73.69 -> 63.58 req/s`).

---

## 3. Concurrency Race, Rate Limiting & Test Verification

| Verification Check | Observed Result |
| :--- | :--- |
| **25-Thread Concurrent Idempotency Race** *(25 simultaneous `POST /api/v1/notifications` calls sharing one `Idempotency-Key`)* | `1` fresh `HTTP 202` (`Idempotent-Replay: false`), `16` replays (`Idempotent-Replay: true`), `8` in-flight conflict rejections (`HTTP 409`); **exactly `1` notification row persisted in PostgreSQL (`0` duplicates)** |
| **Redis Lua Token-Bucket Rate Limiter** *(130 rapid requests against default `100 req/min` tenant)* | `109` accepted (`HTTP 202`, 100 initial capacity + millisecond token refill during burst), `21` throttled (`HTTP 429`) |
| **Automated Test Suites** | Backend `./mvnw test`: **1,304 passed, 0 failed, 0 skipped** (JUnit 5 + Testcontainers) · Frontend `npm test`: **145 passed** across **42** test suites |

---

## 4. Reproduce Locally

```powershell
# 1. Start core stack + application
docker compose -f infra/docker-compose.yml --profile app up -d

# 2. Seed local demo tenants & API keys
.\scripts\seed-demo-tenant.ps1

# 3. Run k6 ingestion benchmark (requires grafana/k6 or local k6 binary)
$env:API_KEY = "<your-tenant-api-key>"
docker run --rm --network host -i grafana/k6 run -e BASE_URL=http://localhost:8080 -e API_KEY=$env:API_KEY -e VUS=120 -e DURATION=30s - < scripts/perf/k6-notification-load.js

# 4. Run 25-thread idempotency race check
.\scripts\test-idempotency-race.ps1
```
