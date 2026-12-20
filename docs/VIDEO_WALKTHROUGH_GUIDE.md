# Video Walkthrough Guide — Unified Service Scheduler (Scenario A)

Preparation script and screen-share cue sheet for **Deliverable #3** (5–10 minute recorded video presentation).

- **Target Runtime**: **~7:45** (comfortably inside Keyloop's 5–10 minute requirement)
- **Scenario**: Scenario A — *The Unified Service Scheduler* (Keyloop **Ownership** domain)
- **Layer & Stack**: **Backend** · Java 25 (LTS) · Spring Boot `4.2.1` (Virtual Threads) · Apache Maven (`mvnw`) · PostgreSQL 17 · MapStruct `1.6.3` · Springdoc OpenAPI `3.2.1` · Testcontainers 2.x

---

## Run-of-Show Overview

| # | Section | Target Time | Cumulative | What Is On Screen |
| :---: | :--- | :---: | :---: | :--- |
| 1 | Introduction & Chosen Scenario | `0:45` | `0:00 – 0:45` | Title card / camera + `README` or `pom.xml` header |
| 2 | System Design & Implementation Highlights | `2:15` | `0:45 – 3:00` | `docs/SYSTEM_DESIGN.md` (+ PNG diagrams), key code tabs |
| 3 | AI Collaboration Story | `1:30` | `3:00 – 4:30` | `AGENTS.md` + `docs/SYSTEM_DESIGN.md` §9 |
| 4 | Live Application & Test Demonstration | `2:15` | `4:30 – 6:45` | Terminal (`mvnw`, `demo.ps1`), Swagger UI, `/actuator/prometheus`, ECS logs |
| 5 | What I Learned & Challenges Faced | `1:00` | `6:45 – 7:45` | `TechnicianRepository.java`, `GlobalExceptionHandler.java`, `GistExclusionIT.java` |

> **Pacing Tip**: Keep talking points crisp and conversational—treat this as a walkthrough for a senior engineer reviewing your PR, not a line-by-line code reading.

---

## 1. Introduction & Chosen Scenario (`0:45` | `0:00 – 0:45`)

**On Screen**: Camera or repo root (`unified-service-scheduler`), briefly showing `pom.xml` (`java.version = 25`, Spring Boot `4.2.1`).

**Talking Points / Script Cue**:
- **Self-Intro** *(replace placeholders before recording)*:
  > "Hi, I'm **[Your Name]**, a **[Your Role / Background]**. In this video I'll walk through my solution for the Keyloop Technical Assessment—**Scenario A: The Unified Service Scheduler**, from Keyloop's **Ownership** domain."
- **Why Scenario A**:
  - Real dealership service booking replaces error-prone spreadsheets/legacy DMS workflows with strict capacity guarantees: every confirmed booking must pair a compatible `ServiceBay` *and* a qualified `Technician` continuously for the full job duration.
- **Why Backend**:
  - The hardest engineering problems here are **transactional concurrency, interval conflict resolution, and resource-scarcity allocation**—not UI styling. Choosing the Backend layer lets me prove real database-enforced invariants rather than mocking an API behind a frontend.
- **Why This Stack**:
  - **Java 25 + Spring Boot `4.2.1`** with Virtual Threads enabled (`spring.threads.virtual.enabled=true`) for clean, debuggable imperative `@Transactional` code on I/O-bound database work, paired with **PostgreSQL 17** for real ACID transactions and GiST exclusion constraints.

---

## 2. System Design & Implementation Highlights (`2:15` | `0:45 – 3:00`)

**On Screen**: Pre-opened tabs in order:
1. `docs/SYSTEM_DESIGN.md` (have `docs/diagrams/01-system-architecture.png`, `02-entity-relationship.png`, `03-availability-flow.png`, and `04-booking-concurrency-flow.png` ready in case your Markdown viewer doesn't render Mermaid diagrams cleanly).
2. `src/main/java/com/trietng/scheduler/domain/ResourceAllocator.java` (or mention `BayType`, `TimeSlot`, `ResourceAllocator`).
3. `src/main/resources/db/migration/V1__init_schema.sql`.
4. `src/main/java/com/trietng/scheduler/config/CorrelationIdFilter.java` and `SchedulerMetrics.java`.

**Talking Points / Script Cue**:
- **Architecture — Classic Layered + Pure Functional Core** (`~0:30`):
  - Show **Figure 1** (`01-system-architecture.png`). Intentionally synchronous **REST + PostgreSQL ACID** (no event bus or premature distributed complexity).
  - Clean layered flow: `api` → `service` → `repository`, sharing `domain`.
  - Pure, framework-free scheduling core (`BayType`, `TimeSlot`, `ResourceAllocator`) keeps the trickiest rules trivial to unit-test with zero Spring context or Docker.
  - Note the clear boundary between the **Part 2 implemented service** and the **target production perimeter** (API Gateway with OAuth2/OIDC, Prometheus/Grafana, OTel collector, centralized logs).
- **Documented Domain Assumptions** (`~0:30`):
  - Call out the ambiguity table in `docs/SYSTEM_DESIGN.md` §2:
    1. **Server-derived duration**: `end_time = start_time + service_types.duration_minutes` (clients cannot forge durations).
    2. **Half-open UTC intervals `[start_time, end_time)`**: back-to-back bookings (`09:00–10:00` and `10:00–11:00`) do **not** overlap.
    3. **Dealership operating hours**: validated in the dealership's IANA timezone (e.g., `Europe/London`) on the same business day and strictly in the future relative to an injected UTC `Clock`.
    4. **Scarcity-preserving pairing**: exact `BayType` match before fallback (`STANDARD` may fall back to `HEAVY_DUTY`/`EV_EQUIPPED`, never `MOT_LANE`); qualified technician with the *fewest* total qualifications first; tie-break by lowest `id` to protect scarce EV/MOT capacity.
- **Right-Sized Concurrency (Defense-in-Depth)** (`~0:45`):
  - Show **Figure 2 & Figure 4** (`02-entity-relationship.png`, `04-booking-concurrency-flow.png`).
  - Rather than a one-size-fits-all lock, each hazard uses the simplest right-sized mechanism:
    - **Creation retries**: Nullable `UNIQUE (idempotency_key)` directly on `appointments`. On replay, compare `(dealershipId, serviceTypeId, vehicle, startTime)` directly against the stored row—replay returns the original booking, payload mismatch returns `422`.
    - **Concurrent mutations / cancellations**: JPA `@Version` + HTTP `ETag` / `If-Match` (`412 Precondition Failed` on stale header, `409 Conflict` on concurrent version clash).
    - **Phantom double-booking race**: Two layers:
      - *Layer 1 (Application)*: Canonical `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) lock order—**`vehicle → service_bays (ORDER BY id ASC) → technicians (ORDER BY id ASC)`**—prevents deadlocks and gives precise domain conflict codes (`VEHICLE_ALREADY_BOOKED`, `NO_COMPATIBLE_BAY_AVAILABLE`, `NO_QUALIFIED_TECHNICIAN_AVAILABLE`).
      - *Layer 2 (Database Engine)*: PostgreSQL **`btree_gist` partial exclusion constraints** (`WHERE status = 'CONFIRMED'`) on `service_bay_id`, `technician_id`, and `vehicle_id` reject overlapping inserts with SQLSTATE `23P01` even if app locks are ever bypassed.
- **Production Observability** (`~0:30`):
  - **Structured logs**: Spring Boot 4 native ECS JSON (`logging.structured.format.console=ecs`) with **zero PII** (internal numeric IDs and outcomes only—no names, emails, phones, or full VINs).
  - **Correlation IDs**: `CorrelationIdFilter` honors/generates `X-Request-ID`, sanitizes control chars, and clears SLF4J `MDC` in a `finally` block (critical with virtual threads).
  - **Metrics & Tracing**: Micrometer/Prometheus at `/actuator/prometheus` (`scheduler.booking.requests.total`, `scheduler.booking.conflicts.total`, `scheduler.allocation.duration`, `scheduler.availability.lookup.duration`) and OpenTelemetry `@Observed` spans (`scheduler.booking.create`, `scheduler.availability.lookup`).

---

## 3. AI Collaboration Story (`1:30` | `3:00 – 4:30`)

*(Matches Keyloop's 1–2 minute GenAI collaboration guideline.)*

**On Screen**: `AGENTS.md` and `docs/SYSTEM_DESIGN.md` §9 (*GenAI Collaboration in the Design Phase*).

**Talking Points / Script Cue**:
- **Design-First Gate** (`~0:20`):
  - I explicitly rejected letting the AI jump straight from the PDF prompt into code generation. I enforced a dedicated review gate for `docs/SYSTEM_DESIGN.md` first so every domain rule and concurrency trade-off was scrutinized before scaffolding a single line of Java.
- **KISS Pushback Against AI Over-Engineering** (`~0:30`):
  - AI models naturally gravitate toward speculative "resume-driven" enterprise patterns. I pushed back on early drafts and cut:
    - Transactional Outbox / Event Bus subsystem (kept core booking synchronous ACID).
    - Separate Stripe-style `idempotency_records` JSONB table and redundant `request_hash` column (replaced with nullable `UNIQUE (idempotency_key)` + direct field comparison).
    - Heavy tactical DDD duplicate entity/domain mappers and unnecessary auth boilerplate.
  - *Key philosophy*: When AI lowers the cost of future refactoring, over-engineering upfront only increases cognitive load and defect surface area.
- **Interrogating Non-Obvious Tech Decisions** (`~0:20`):
  - Before accepting any AI recommendation, I verified *how* it works and whether it earned its keep: `btree_gist` exclusion constraints, Maven Wrapper (`mvnw`), `BIGINT` identity keys vs. `UUID`, `@Version` alongside `idempotency_key`, compile-time **MapStruct `1.6.3`** (`unmappedTargetPolicy = ERROR`), and keeping the dependency tree lean (**no Lombok, no H2, no QueryDSL**).
- **Workflow Discipline — `AGENTS.md` + Multi-Agent TDD** (`~0:20`):
  - Encoded every architectural invariant, naming rule, and forbidden-dependency constraint in `AGENTS.md`.
  - Used a **Neon** orchestrator coordinating parallel **Helium (High)** workers in isolated git worktrees, with every slice executed in strict **Red → Green → Refactor TDD**—tests written first from `SYSTEM_DESIGN.md` invariants to avoid AI confirmation bias.

---

## 4. Live Application & Test Demonstration (`2:15` | `4:30 – 6:45`)

**On Screen**: Side-by-side Windows Terminal (PowerShell) and browser.

> **Important**: Have **Docker Desktop running** before you hit record so Testcontainers (`verify`) and `docker compose up -d` start smoothly.

### Step-by-Step Demo Checklist

1. **Fast Unit & WebMVC Suite (Zero Docker)** (`~0:20`):
   ```powershell
   .\mvnw.cmd test
   ```
   - Point out **88/88 green tests** across 10 `*Test.java` files covering Domain (`BayTypeTest`, `TimeSlotTest`, `ResourceAllocatorTest`), Service (`AppointmentBookingServiceTest`, `AvailabilityServiceTest`), API/Mapper (`AppointmentControllerTest`, `AvailabilityControllerTest`, `DealershipControllerTest`, `SchedulerMapperTest`), and Config (`CorrelationIdFilterTest`).

2. **PostgreSQL 17 Integration & Concurrency Proof** (`~0:30`):
   - *Option A (live run if pre-warmed and Docker is fast, or show pre-run output tab to stay under 8 minutes)*:
     ```powershell
     .\mvnw.cmd verify
     ```
   - Point out **95/95 verified tests** overall (**88/88** Surefire `*Test` + **7/7** Failsafe PostgreSQL 17 `*IT` via Testcontainers).
   - Highlight **5 `*IT.java` files** (`AbstractPostgresIT` shared `postgres:17-alpine` container + 4 concrete Testcontainers suites, 7 `@Test` methods):
     - `BookingFlowIT`: full discovery → availability → booking → conflict → cancel → re-book flow.
     - `GistExclusionIT`: bypasses service layer via JDBC to prove `23P01` exclusion constraints on bay, tech, and vehicle, while allowing adjacent `[10:00, 11:00)` / `[11:00, 12:00)` and overlapping `CANCELLED` rows.
     - `IdempotencyAndOptimisticLockIT`: replay, `422` payload mismatch, `412` stale `If-Match`, double-cancel, and JPA `@Version` clash.
     - `ConcurrentBookingRaceIT`: fires **20 virtual threads** simultaneously against a `CountDownLatch` barrier on **20 distinct vehicles** competing for `MAN-NORTH`'s single EV slot (`EV_BATTERY_DIAG`) → asserts **exactly `1 × 201 Created`**, **`19 × 409 Conflict`**, **zero `5xx`**, and `COUNT(*) = 1` in PostgreSQL.

3. **Boot the App & Inspect Swagger UI** (`~0:30`):
   ```powershell
   docker compose up -d
   .\mvnw.cmd spring-boot:run
   ```
   - Keep this terminal visible (for ECS JSON logs in Step 5).
   - Open **`http://localhost:8080/swagger-ui/index.html`** and flash the `/api/v1` endpoints (`dealerships`, `service-types`, `availability`, `appointments`, `cancel`).

4. **Run the End-to-End Demo Harness** (`~0:40`):
   In a second PowerShell tab:
   ```powershell
   .\scripts\demo.ps1
   ```
   - Narrate the **8 automated steps** as they print:
     - Steps 1–3: Discover `MAN-NORTH` (seeded with 1 `EV_EQUIPPED` bay and 1 `EV_HIGH_VOLTAGE` tech so contention is deterministic), `EV_BATTERY_DIAG` (120 min), and the next weekday's first bookable slot.
     - Step 4: Book appointment with `Idempotency-Key` → **`201 Created`** + `ETag`.
     - Step 5: Replay the exact same `Idempotency-Key` → returns the **identical appointment ID** (no duplicate row).
     - Step 6: Book a second distinct vehicle on the same slot → **`409 Conflict`** with **RFC 9457 `ProblemDetail`** (`errorCode`).
     - Step 7: Cancel using **`If-Match: "<version>"`** → **`200 OK`**, `status=CANCELLED`.
     - Step 8: Re-book the freed slot with vehicle #2 → **`201 Created`**.

5. **Flash Observability Outputs** (`~0:15`):
   - Open **`http://localhost:8080/actuator/prometheus`** in the browser and `Ctrl+F` for `scheduler_booking` to show `scheduler_booking_requests_total` and `scheduler_booking_conflicts_total` counters (plus `scheduler_allocation_duration` timer).
   - Switch briefly to the app terminal to point out **ECS structured JSON logs** showing `requestId`, `booking_outcome=...`, and numeric IDs only (**zero PII**).

---

## 5. What I Learned & Challenges Faced (`1:00` | `6:45 – 7:45`)

**On Screen**: Briefly flash `TechnicianRepository.java` (lines 28–42), `GlobalExceptionHandler.java` (line 24), and `GistExclusionIT.java` (lines 110–120).

**Talking Points / Script Cue** (hit all 5 crisp technical nuggets in ~12 seconds each):
1. **PostgreSQL Rejects `SELECT DISTINCT ... FOR UPDATE`**:
   - Joining `technician_qualifications` with `DISTINCT` fails under `PESSIMISTIC_WRITE` in PostgreSQL. Solved cleanly in `TechnicianRepository.findActiveQualifiedForUpdate` using JPQL `:qualification member of t.qualifications`, which Hibernate compiles into an `EXISTS` subquery with no `DISTINCT`.
2. **Java 25 + Mockito `5.24.0` `-javaagent` Requirement**:
   - Running Mockito unit tests on a fresh JDK 25 container requires `-javaagent:.../mockito-core-5.24.0.jar` because dynamic self-attach is restricted by default; keeping our domain rules pure Java kept core tests fast and mock-free.
3. **Non-UTC Host Timezone Trap (`TIME` Columns)**:
   - Live smoke testing on Windows (`SE Asia Standard Time`, where `1970-01-01` had a `UTC+8` offset) caught `pgjdbc` + `hibernate.jdbc.time_zone: UTC` shifting PostgreSQL `08:30–17:30` operating hours to `16:30–01:30`. Fixed permanently by setting `TimeZone.setDefault(TimeZone.getTimeZone("UTC"))` at the start of `SchedulerApplication.main(...)`.
4. **Spring Boot `4.2.1` Modularization & `HttpStatus.valueOf(422)`**:
   - Boot 4 splits starters and test slices (`spring-boot-starter-webmvc`, `spring-boot-starter-webmvc-test`, `spring-boot-starter-data-jpa-test`, `spring-boot-starter-flyway`, `spring-boot-starter-opentelemetry`). In Spring Framework 7, `422` shifted to *Unprocessable Content*, so `GlobalExceptionHandler` explicitly declares `HttpStatus.valueOf(422)`.
4. **Testcontainers 2.x API & `runtime`-Scoped `PSQLException`**:
   - Testcontainers 2.x uses the non-generic `org.testcontainers.postgresql.PostgreSQLContainer` (`testcontainers-postgresql` / `testcontainers-junit-jupiter` artifacts). Because the PostgreSQL JDBC driver is intentionally `runtime`-scoped in `pom.xml`, `GistExclusionIT` inspects standard `java.sql.SQLException#getSQLState()` for `"23P01"` instead of coupling tests to driver internals.
5. **`btree_gist` DDL Lock-In Trade-Off**:
   - `EXCLUDE USING gist` ties `V1__init_schema.sql` to PostgreSQL (ruling out H2 in-memory tests). That's an intentional trade-off: real services rarely swap RDBMS vendors, Testcontainers keeps CI faithful to production, and Java domain/service code stays vendor-neutral behind `DataIntegrityViolationException`.

**Closing Line (`~0:05`)**:
> "Thanks for watching! The full design doc, rendered diagrams, test suite, and demo harness are all in the repository—I'm happy to dive deeper into any part during the interview."

---

## Pre-Recording Checklist

Complete this quick checklist 5 minutes before hitting Record so you can nail it in one take:

- [ ] **Docker Desktop is running** (`docker info` succeeds cleanly).
- [ ] **Port `8080` and `5432` are free** (no leftover `scheduler-postgres` or old `spring-boot:run` session).
- [ ] **Warm Maven / Testcontainers cache** (run `.\mvnw.cmd verify` once beforehand so images/dependencies are cached and nothing downloads slowly on camera).
- [ ] **Pre-open clean editor tabs** in order:
  1. `pom.xml`
  2. `docs/SYSTEM_DESIGN.md` + `docs/diagrams/01–04*.png` (in case Mermaid preview lags)
  3. `AGENTS.md`
  4. `src/main/java/com/trietng/scheduler/repository/TechnicianRepository.java`
  5. `src/main/java/com/trietng/scheduler/api/GlobalExceptionHandler.java`
  6. `src/test/java/com/trietng/scheduler/integration/GistExclusionIT.java`
  7. `src/test/java/com/trietng/scheduler/concurrency/ConcurrentBookingRaceIT.java`
- [ ] **Pre-open 2 PowerShell tabs** in repo root with bumped font size (`14–16pt`) for readability.
- [ ] **Pre-open browser** with 2 bookmark tabs (ready to refresh once app starts):
  - `http://localhost:8080/swagger-ui/index.html`
  - `http://localhost:8080/actuator/prometheus`
- [ ] **Reset demo DB state** if you rehearsed `demo.ps1` (`docker compose down -v` then `docker compose up -d` before recording, or know that `demo.ps1` uses timestamp-suffixed keys/VINs and cancels/re-books cleanly).
- [ ] **Replace `[Your Name]` / `[Your Role]`** cues in your head (or jot a sticky note) and silence desktop notifications (Do Not Disturb).
- [ ] **Quick audio & screen-share test**: record 10 seconds to confirm mic volume and legible terminal contrast.
- [ ] **Timer visible** off-screen targeting **7:00–8:30** total (hard bounds: **5:00 min – 10:00 max**).
