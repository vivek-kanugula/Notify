param(
  [string]$BaseUrl = "https://notify.vivekstack.dev",
  [string]$Email = "demo@gmail.com",
  [string]$Password = "DemoTenant2026!"
)

$ErrorActionPreference = "Stop"

Write-Host "Authenticating as $Email on $BaseUrl..." -ForegroundColor Cyan
$login = Invoke-RestMethod -Uri "$BaseUrl/auth/login" -Method Post -ContentType "application/json" -Body (@{
  email = $Email
  password = $Password
} | ConvertTo-Json)

$token = $login.accessToken
$headers = @{
  Authorization = "Bearer $token"
  "Content-Type" = "application/json"
}

$me = Invoke-RestMethod -Uri "$BaseUrl/auth/me" -Headers $headers
Write-Host "Authenticated! Tenant ID: $($me.tenantId)" -ForegroundColor Green

# 1. Templates
$templates = @(
  @{
    name = "order-confirmation"
    channel = "EMAIL"
    subject = "Your order #{{orderId}} has shipped!"
    body = "Hello {{name}}, your order #{{orderId}} is on its way via {{carrier}}. Tracking: {{trackingNumber}}."
    description = "Order shipment confirmation email"
  },
  @{
    name = "security-login-alert"
    channel = "IN_APP"
    subject = "New session login detected"
    body = "A new login was recorded for {{user}} from IP {{ipAddress}}. Verify your account settings if this was not you."
    description = "In-app security notification"
  },
  @{
    name = "invoice-payment-webhook"
    channel = "WEBHOOK"
    subject = "Webhook: payment.succeeded"
    body = '{"event":"payment.succeeded","invoiceId":"INV-9421","amount":149.00,"currency":"USD"}'
    description = "Customer billing webhook event"
  },
  @{
    name = "promotional-newsletter"
    channel = "EMAIL"
    subject = "Exclusive early access: Spring 2027 Releases"
    body = "Hi {{name}}, get 20% off all developer platform subscriptions."
    description = "Marketing email newsletter"
  }
)

foreach ($t in $templates) {
  try {
    $created = Invoke-RestMethod -Uri "$BaseUrl/api/v1/templates" -Method Post -Headers $headers -Body ($t | ConvertTo-Json)
    Write-Host " Created template: $($created.name) ($($created.channel))" -ForegroundColor Green
  } catch {
    Write-Host " Template '$($t.name)' already exists or skipped." -ForegroundColor Yellow
  }
}

# 2. IN_APP Notifications (These deliver immediately via In-App Worker)
$inAppNotifs = @(
  @{ channel = "IN_APP"; recipient = "demo-user"; subject = "Welcome to Notify Live Demo"; body = "Explore the real-time Lifecycle Rail, live SSE inbox stream, and audit timeline." },
  @{ channel = "IN_APP"; recipient = "sarah.chen"; subject = "Security Advisory: TLS 1.3 Cipher Suite Enabled"; body = "All inbound traffic is now enforced with AES-256-GCM cryptographic suites." },
  @{ channel = "IN_APP"; recipient = "alex.dev"; subject = "Kafka Outbox Pipeline Latency SLA: 3.8ms"; body = "Cluster throughput p95 latency is well within the 15ms target." },
  @{ channel = "IN_APP"; recipient = "billing-admin"; subject = "Daily Reconciler Audit: 0 Drift Detected"; body = "Automated transactional outbox reconciler completed sweep successfully." },
  @{ channel = "IN_APP"; recipient = "ops-team"; subject = "ZGC Garbage Collector Metrics Healthy"; body = "JVM pause time p99 is under 1.2ms with virtual threads active." }
)

Write-Host "`nDispatching IN_APP notifications..." -ForegroundColor Cyan
foreach ($n in $inAppNotifs) {
  $sent = Invoke-RestMethod -Uri "$BaseUrl/api/v1/notifications" -Method Post -Headers $headers -Body ($n | ConvertTo-Json)
  Write-Host " Dispatched IN_APP ($($n.recipient)): $($sent.id) -> $($sent.status)" -ForegroundColor Green
}

# 3. EMAIL Notifications (Worker will attempt Resend delivery; unverified domain transitions cleanly to FAILED)
$emailNotifs = @(
  @{ channel = "EMAIL"; recipient = "customer.alpha@example.com"; subject = "Invoice #INV-2026-001 Past Due"; body = "Please remit payment for invoice INV-2026-001 by end of business." },
  @{ channel = "EMAIL"; recipient = "billing.team@example.com"; subject = "Payment Gateway Webhook Timeout"; body = "Third-party payment receiver returned HTTP 504 Gateway Timeout." },
  @{ channel = "EMAIL"; recipient = "devops.lead@example.com"; subject = "High Throughput Alert: Ingress Spiked to 12,000 req/s"; body = "Automatic rate limiters engaged to protect downstream database pools." }
)

Write-Host "`nDispatching EMAIL notifications..." -ForegroundColor Cyan
foreach ($e in $emailNotifs) {
  $sent = Invoke-RestMethod -Uri "$BaseUrl/api/v1/notifications" -Method Post -Headers $headers -Body ($e | ConvertTo-Json)
  Write-Host " Dispatched EMAIL ($($e.recipient)): $($sent.id) -> $($sent.status)" -ForegroundColor Yellow
}

# 4. WEBHOOK Notifications
$webhookNotifs = @(
  @{ channel = "WEBHOOK"; recipient = "https://httpbin.org/post"; subject = "Order Dispatch Event #ORD-841"; body = '{"event":"order.dispatched","orderId":"ORD-841","carrier":"FedEx"}' },
  @{ channel = "WEBHOOK"; recipient = "https://httpbin.org/status/500"; subject = "Failing Downstream Receiver Simulation"; body = '{"event":"test.failure","reason":"simulated_error"}' }
)

Write-Host "`nDispatching WEBHOOK notifications..." -ForegroundColor Cyan
foreach ($w in $webhookNotifs) {
  $sent = Invoke-RestMethod -Uri "$BaseUrl/api/v1/notifications" -Method Post -Headers $headers -Body ($w | ConvertTo-Json)
  Write-Host " Dispatched WEBHOOK ($($w.recipient)): $($sent.id) -> $($sent.status)" -ForegroundColor Magenta
}

Write-Host "`nWaiting 3 seconds for workers to process dispatches..." -ForegroundColor Cyan
Start-Sleep -Seconds 3

Write-Host "`nChecking Notification List for $Email..." -ForegroundColor Cyan
$list = Invoke-RestMethod -Uri "$BaseUrl/api/v1/notifications?limit=20" -Method Get -Headers $headers
$summary = $list.content | Group-Object status | Select-Object Name, Count
$summary | Format-Table -AutoSize
