# Unified Service Scheduler

**Scenario A — The Unified Service Scheduler (Keyloop Ownership Domain)**

A synchronous, strongly consistent automotive workshop booking service built with **Java 25 (LTS)**, **Spring Boot `4.2.1`** (Virtual Threads enabled), **PostgreSQL 17**, **Flyway**, **MapStruct `1.6.3`**, and **OpenAPI 3.1 (`springdoc-openapi` `3.2.1`)**.

Root package: `com.trietng.scheduler`

## Documentation Links

- **[System Design Document](docs/SYSTEM_DESIGN.md)** — Architecture, ambiguity resolutions, concurrency proofs, trade-offs, and rendered PNG diagram fallbacks (`docs/diagrams/`).
- **[Engineering & Commit Conventions](AGENTS.md)** — Coding standards, dependency policy, non-negotiable domain invariants, and TDD workflow.
- **[Video Walkthrough Guide](docs/VIDEO_WALKTHROUGH_GUIDE.md)** — Companion guide for the demo walkthrough *(Deliverable #3)*.

---

## Architecture & Key Engineering Highlights

- **Classic Layered Spring Boot 4 + Pure Core**: Organized as `api` → `service` → `repository` sharing `domain`, with a framework-free scheduling core (`BayType`, `TimeSlot`, `ResourceAllocator`) that is trivial to unit test.
- **Defense-in-Depth Concurrency**:
  1. **Layer 1 (Application)**: Inside `@Transactional`, `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) locks are acquired in strict canonical order: `vehicle → service_bays (ORDER BY id ASC) → technicians (ORDER BY id ASC)` to eliminate deadlocks and give precise conflict diagnostics.
  2. **Layer 2 (Database Engine)**: PostgreSQL `btree_gist` partial exclusion constraints (`WHERE (status = 'CONFIRMED')`) on `service_bay_id`, `technician_id`, and `vehicle_id` mathematically prevent overlapping half-open `[start_time, end_time)` bookings even across replicas or bypassed locks.
- **Idempotency & Safe Mutations**: Creation retries are deduplicated via a nullable `UNIQUE (idempotency_key)` column directly on `appointments` with direct comparison of `(dealershipId, serviceTypeId, vehicle, startTime)` (`422` on mismatch)—no extra idempotency table or hash column. Mutations/cancellations use JPA `@Version` optimistic locking paired with HTTP `ETag` / `If-Match`.
- **Scarcity-Preserving Resource Allocation**:
  - **Bay**: Exact `BayType` match first; `STANDARD` jobs may fall back to `HEAVY_DUTY` or `EV_EQUIPPED` (never `MOT_LANE`); tie-break by lowest `id`.
  - **Technician**: Active qualified technician with the fewest total qualifications first (preserving multi-skilled EV/MOT specialists); tie-break by lowest `id`.
- **Server-Derived Duration & Timezones**: `end_time = start_time + serviceType.durationMinutes` is computed server-side in UTC half-open intervals `[start_time, end_time)` and validated on the same business day against the dealership's IANA timezone and `[open_time, close_time]` window.
- **Compile-Time Boundary Mapping & RFC 9457 Errors**: Immutable Java `record` DTOs mapped via MapStruct `1.6.3` (`unmappedTargetPolicy = ERROR`); all 4xx/5xx responses return RFC 9457 `ProblemDetail` (`application/problem+json`) with a machine-readable `errorCode` property.
- **Zero-PII Observability**: Spring Boot 4 native ECS JSON stdout logs (`logging.structured.format.console=ecs`), `CorrelationIdFilter` propagating `X-Request-ID` with virtual-thread-safe `MDC` cleanup in `finally`, Micrometer/Prometheus business & RED metrics, and OpenTelemetry tracing (`@Observed`). Logs record internal numeric IDs and outcomes only—never customer names, emails, phone numbers, or full VINs.

---

## Prerequisites

- **Java 25 (LTS)** (verified locally on OpenJDK `25.0.5.1 LTS`)
- **Docker Desktop** (for PostgreSQL 17 locally and Testcontainers `*IT` verification)
- **No Maven installation required** — the included Maven Wrapper (`mvnw` / `mvnw.cmd`) automatically bootstraps **Apache Maven `3.10.2`**.

---

## Quickstart (Build & Run)

### Option A — Local Spring Boot + PostgreSQL 17 (Recommended)

Start PostgreSQL 17 manually with Docker Compose, then launch the app via Maven Wrapper:

**PowerShell (Windows):**
```powershell
docker compose up -d
.\mvnw.cmd spring-boot:run
```

**Bash (macOS / Linux):**
```bash
docker compose up -d
./mvnw spring-boot:run
```

> **Note**: `spring-boot-docker-compose` defaults to disabled (`SPRING_DOCKER_COMPOSE_ENABLED=false`) in `src/main/resources/application.yml` so `spring-boot:run` connects directly to PostgreSQL on `localhost:5432` (works seamlessly with Docker in WSL or an already-running `docker compose up -d`). Set `SPRING_DOCKER_COMPOSE_ENABLED=true` to have Spring Boot auto-start `compose.yaml` on hosts with a local `docker` CLI.

### Option B — Multi-Stage Docker Build (App Image)

Build the non-root Eclipse Temurin 25 runtime image from the repository `Dockerfile`:

```bash
docker build -t unified-service-scheduler .
```

### Key Local URLs

| Endpoint | Purpose |
| :--- | :--- |
| `http://localhost:8080/swagger-ui/index.html` | Interactive OpenAPI 3.1 Swagger UI |
| `http://localhost:8080/v3/api-docs` | Machine-readable OpenAPI 3.1 JSON schema |
| `http://localhost:8080/actuator/health` | Aggregate health check |
| `http://localhost:8080/actuator/health/liveness` | Liveness probe |
| `http://localhost:8080/actuator/health/readiness` | Readiness probe (verifies PostgreSQL connectivity) |
| `http://localhost:8080/actuator/prometheus` | Prometheus metrics scrape endpoint |

Default PostgreSQL connection (`compose.yaml` / `application.yml`): `jdbc:postgresql://localhost:5432/scheduler` (user/password `scheduler`, overridable via `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, and `PORT`).

---

## API Reference & Examples (`/api/v1`)

### Endpoint Summary

| Method & Path | Purpose | Key Status Codes |
| :--- | :--- | :--- |
| `GET /api/v1/dealerships` | List dealerships with operating hours, service bays, and technicians | `200` |
| `GET /api/v1/service-types` | List service catalog (duration, required qualification, bay type) | `200` |
| `GET /api/v1/dealerships/{dealershipId}/availability` | Query 30-min bookable slots for `serviceTypeId` & `date` (optional `startTime` filter) | `200`, `404` |
| `POST /api/v1/appointments` | Check real-time capacity & book atomically (optional `Idempotency-Key`; returns `Location` + `ETag`) | `201`, `400`, `404`, `409`, `422` |
| `GET /api/v1/appointments` | List/filter appointments (`dealershipId`, `date`, `vin`, `status`) | `200` |
| `GET /api/v1/appointments/{id}` | Fetch a single appointment with `ETag` (`"<version>"`) | `200`, `404` |
| `POST /api/v1/appointments/{id}/cancel` | Cancel an appointment (`@Version` + optional `If-Match`) and release capacity | `200`, `404`, `409`, `412` |

### Seeded Reference Data (`V2__seed_reference_data.sql`)

- **Dealerships**: `LON-CENTRAL` (id `1`, 4 bays, 4 techs, `08:00–18:00` `Europe/London`), `MAN-NORTH` (id `2`, 2 bays: 1 `STANDARD` + 1 `EV_EQUIPPED`, 2 techs: 1 generalist + 1 EV specialist, `08:30–17:30` `Europe/London` — ideal for scarcity and contention demos).
- **Service Types**: `OIL_CHANGE` (id `1`, 60m), `BRAKE_SERVICE` (id `2`, 90m), `EV_BATTERY_DIAG` (id `3`, 120m, `EV_EQUIPPED` / `EV_HIGH_VOLTAGE`), `ANNUAL_MOT` (id `4`, 60m).
- **Sample Vehicles**: `WVWZZZ1KZAW123456` (Volkswagen Golf 2022, `oliver.grant@example.com`), `5YJ3E1EA7LF987654` (Tesla Model 3 2024, `sophia.martin@example.com`).

### Automated Client Test Harnesses

For an end-to-end 8-step walkthrough (discovery → availability → idempotent booking → replay → `409` conflict → `If-Match` cancellation → re-booking the freed slot):

```powershell
# PowerShell (Windows)
.\scripts\demo.ps1
```

```bash
# Bash (macOS / Linux; requires curl and jq)
./scripts/demo.sh
```

### `curl` Examples

Replace `2026-12-22` with a future weekday date (in `Europe/London` operating hours).

**1. Check availability at `MAN-NORTH` (id `2`) for `EV_BATTERY_DIAG` (id `3`):**
```bash
curl -sS "http://localhost:8080/api/v1/dealerships/2/availability?serviceTypeId=3&date=2026-12-22"
```

**2. Book an appointment with `Idempotency-Key` and `X-Request-ID`:**
```bash
curl -i -sS -X POST "http://localhost:8080/api/v1/appointments" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: ev-demo-key-001" \
  -H "X-Request-ID: readme-demo-001" \
  -d '{
    "dealershipId": 2,
    "serviceTypeId": 3,
    "startTime": "2026-12-22T10:00:00Z",
    "customer": {
      "fullName": "Demo Driver One",
      "email": "demo.one@example.com",
      "phone": "+442079460901"
    },
    "vehicle": {
      "vin": "1HGCM82633A123456",
      "make": "Polestar",
      "model": "2",
      "modelYear": 2025
    }
  }'
```
Returns `201 Created`, `Location: /api/v1/appointments/{id}`, and `ETag: "0"`.

**3. RFC 9457 `ProblemDetail` conflict when booking a second vehicle into the same `EV_EQUIPPED` slot at `MAN-NORTH` (`409 Conflict`):**
```bash
curl -i -sS -X POST "http://localhost:8080/api/v1/appointments" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: ev-demo-key-002" \
  -d '{
    "dealershipId": 2,
    "serviceTypeId": 3,
    "startTime": "2026-12-22T10:00:00Z",
    "customer": {
      "fullName": "Demo Driver Two",
      "email": "demo.two@example.com",
      "phone": "+442079460902"
    },
    "vehicle": {
      "vin": "2HGFA16586H654321",
      "make": "Tesla",
      "model": "Model Y",
      "modelYear": 2025
    }
  }'
```
Example `application/problem+json` response:
```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "No compatible service bay available for required type EV_EQUIPPED",
  "errorCode": "NO_COMPATIBLE_BAY_AVAILABLE"
}
```

**4. Cancel using optimistic concurrency (`If-Match` from the `ETag` header):**
```bash
curl -i -sS -X POST "http://localhost:8080/api/v1/appointments/1/cancel" \
  -H 'If-Match: "0"' \
  -H "X-Request-ID: readme-cancel-001"
```
Returns `200 OK` with `status: "CANCELLED"` and `ETag: "1"`, immediately freeing the bay, technician, and vehicle. A stale `If-Match` returns `412 Precondition Failed` (`errorCode: "ETAG_MISMATCH"`).

*(You can also book using existing IDs via `"customerId"` and `"vehicleId"` instead of inline `"customer"` and `"vehicle"` objects.)*

---

## Testing & Verification (Surefire vs. Failsafe)

Tests are split into two Maven lifecycles to keep local TDD feedback instant while proving real PostgreSQL 17 behavior in Docker-enabled environments:

### 1. Fast Unit & WebMVC Suite — Surefire (`*Test.java`, zero Docker)

```powershell
.\mvnw.cmd test
```

**Verified result: `88 tests run, 0 failures, 0 errors, 0 skipped`** across 10 `*Test` classes:

| Layer | Test Class | Tests |
| :--- | :--- | ---: |
| Pure Domain Core | `BayTypeTest` | 10 |
| Pure Domain Core | `TimeSlotTest` | 8 |
| Pure Domain Core | `ResourceAllocatorTest` | 7 |
| Service Layer (Mockito + `InOrder` lock order) | `AppointmentBookingServiceTest` | 20 |
| Service Layer (Mockito) | `AvailabilityServiceTest` | 6 |
| REST API (`@WebMvcTest`) | `AppointmentControllerTest` | 21 |
| REST API (`@WebMvcTest`) | `AvailabilityControllerTest` | 3 |
| REST API (`@WebMvcTest`) | `DealershipControllerTest` | 2 |
| Boundary Mapping (MapStruct) | `SchedulerMapperTest` | 5 |
| Observability | `CorrelationIdFilterTest` | 6 |
| **Total** | **10 classes** | **88** |

### 2. PostgreSQL 17 Integration & Concurrency Suite — Failsafe (`*IT.java`, requires Docker)

```powershell
.\mvnw.cmd verify
```

Includes **4 concrete `*IT` classes** (plus shared `AbstractPostgresIT` Testcontainers base — **5 `*IT.java` files total**):
- `BookingFlowIT` — End-to-end Flyway-migrated booking, availability updates, listing filters, and cancellation.
- `IdempotencyAndOptimisticLockIT` — `Idempotency-Key` replay / `422` payload mismatch, `ETag`/`If-Match` `412`, and `@Version` conflict detection.
- `GistExclusionIT` — Direct SQL proofs that PostgreSQL `btree_gist` rejects overlapping `CONFIRMED` rows on bay, technician, and vehicle (`23P01`), while allowing adjacent `[10:00, 11:00)` / `[11:00, 12:00)` slots and overlapping `CANCELLED` rows.
- `ConcurrentBookingRaceIT` — Fires **20 parallel Java 25 virtual threads** with 20 distinct vehicles at the single `EV_EQUIPPED` slot at `MAN-NORTH`, asserting exactly `1 × 201 Created`, `19 × 409 Conflict`, and zero `5xx` errors.

**Verified result: `7 tests run, 0 failures, 0 errors, 0 skipped`** (`BUILD SUCCESS` via WSL Docker `26.1.5` running `eclipse-temurin:25-jdk` against `postgres:17-alpine`):

| Integration Suite | Tests | Verified Behavior |
| :--- | ---: | :--- |
| `ConcurrentBookingRaceIT` | 1 | **20 parallel Java 25 virtual threads** on 20 distinct vehicles racing for `MAN-NORTH`'s single `EV_EQUIPPED` slot → `1 × 201 Created`, `19 × 409 Conflict`, zero `5xx`, zero `23P01` leaks |
| `BookingFlowIT` | 1 | Full Flyway-migrated booking, availability updates, `409` exhaustion, `If-Match` cancellation, and re-booking |
| `GistExclusionIT` | 2 | Direct SQL proofs that PostgreSQL `btree_gist` rejects overlapping `CONFIRMED` bay/tech/vehicle rows (`23P01`), while allowing adjacent `[10:00, 11:00)` / `[11:00, 12:00)` slots and overlapping `CANCELLED` rows |
| `IdempotencyAndOptimisticLockIT` | 3 | `Idempotency-Key` replay / `422` payload mismatch, `ETag`/`If-Match` `412`, double-cancel `409`, and JPA `@Version` clash |
| **Total (Failsafe)** | **7** | **All 4 concrete suites + `AbstractPostgresIT` base (`5` `*IT.java` files total)** |

Live smoke verification against `compose.yaml` (`scheduler-postgres` healthy in 5 s) also verified `/actuator/health` (`UP`), `/swagger-ui/index.html` (`200`), all **8/8 steps** of `.\scripts\demo.ps1`, and `/actuator/prometheus` custom `scheduler_*` metrics.

### Troubleshooting

- **JDK 25 Mockito agent (`MockMaker`)**: On fresh JDK 25 containers/JVMs, Mockito `5.24.0` dynamic self-attach fails unless passed explicitly as a `-javaagent`:
  ```bash
  ./mvnw -DargLine=-javaagent:$HOME/.m2/repository/org/mockito/mockito-core/5.24.0/mockito-core-5.24.0.jar verify
  ```
- **WSL Docker (Windows without Docker Desktop)**: If Docker runs inside WSL rather than Docker Desktop on Windows, run `mvnw verify` inside `eclipse-temurin:25-jdk` with `--network host` and `-v /var/run/docker.sock:/var/run/docker.sock` mounted (stripping CRLF from `mvnw` into `/tmp/mvnw`).
- **Line endings running `mvnw` in Linux/Docker**: The `Dockerfile` already strips CRLF endings (`sed -i 's/\r$//' mvnw`) before invoking `./mvnw`.

---

## AI Collaboration Narrative

In line with Keyloop's expectation to strategically direct, verify, and take ownership of AI-assisted engineering, I treated GenAI as an active engineering collaborator under strict human review gates rather than an autopilot.

### 1. Design-First Review Gate
When I started from the challenge PDF, the AI initially wanted to jump into a bundled design-and-implementation plan. I rejected that approach and required an explicit **design-first gate**: author and review `docs/SYSTEM_DESIGN.md` (with four Mermaid diagrams and rendered PNG fallbacks) before scaffolding a single line of application code. That forced every domain invariant, concurrency choice, and API contract to be challenged while changes were still cheap.

### 2. KISS Pushback Against AI Over-Engineering
AI models naturally gravitate toward speculative enterprise patterns. In early drafts, the AI proposed an event-driven Transactional Outbox / Kafka architecture, a separate Stripe-style JSONB `idempotency_records` table, a redundant `request_hash` column, authentication boilerplate, and full tactical DDD duplicate entity/domain mapper layers. I actively pushed back and pruned every one of those:
- Core booking requires synchronous strong consistency—not eventual consistency and polling.
- Because `appointments` already stores the canonical booking fields, a nullable `UNIQUE (idempotency_key)` column with direct comparison of `(dealershipId, serviceTypeId, vehicle, startTime)` solves retry safety atomically with zero extra tables or hashing.
- When GenAI is in the workflow, refactoring and adding infrastructure later is far cheaper than in traditional development. Keeping the initial system lean reduces cognitive load, verification surface area, and bug risk while leaving clean seams to evolve when real production triggers appear.

### 3. Technical Interrogation & Ownership
Before approving any non-obvious choice, I questioned *how* it works and *whether* it earned its complexity:
- **PostgreSQL `btree_gist` exclusion constraints**: I verified how GiST indexes enforce half-open `tstzrange` non-overlap and accepted the PostgreSQL DDL lock-in trade-off deliberately rather than pretending an H2 in-memory database could prove concurrency safety.
- **Apache Maven Wrapper (`mvnw`)**: Confirmed how it bootstraps Maven `3.10.2` reproducibly so reviewers need only Java 25 and Docker.
- **`BIGINT GENERATED ALWAYS AS IDENTITY` vs. `UUID`**: Chose sequential 8-byte identity keys for cleaner B-tree/GiST indexes and readable URLs, while understanding why server-assigned sequential PKs still require `Idempotency-Key` to prevent duplicate creation retries (and noting OAuth2/opaque references for production enumeration protection).
- **`@Version` alongside `idempotency_key`**: Kept lightweight optimistic locking (`version` + `ETag`/`If-Match`) specifically to protect mutations and cancellations against lost updates—a separate hazard from creation retries.
- **Lean service & mapping choices**: Kept concrete `@Service` classes instead of redundant single-implementation `*Service` / `*ServiceImpl` pairs, and intentionally opted **in** to **MapStruct `1.6.3`** for compile-time HTTP DTO boundary mapping while keeping **Lombok**, **H2**, and **QueryDSL** out.

### 4. Execution & Verification Strategy
Once `docs/SYSTEM_DESIGN.md` was approved, I captured all invariants and conventions in `AGENTS.md`, locked `pom.xml` in Phase 0, and executed parallel **Red → Green → Refactor TDD** slices using **Gemini Neon** as orchestrator/reviewer and **Gemini Helium (High)** workers running in isolated Git worktrees with strictly disjoint file ownership. That setup prevented confirmation bias (tests written from invariants before production code) and surfaced real-world Spring Boot `4.2.1`, PostgreSQL, and Testcontainers details early:
- Avoided `SELECT DISTINCT ... FOR UPDATE` (rejected by PostgreSQL) in `TechnicianRepository.findActiveQualifiedForUpdate` by querying with JPQL `member of`, which Hibernate translates into an `EXISTS` subquery.
- Used `HttpStatus.valueOf(422)` cleanly in `GlobalExceptionHandler` for Spring Framework 7 / Boot `4.2.1` HTTP `422` handling.
- Used Testcontainers 2.x's non-generic `org.testcontainers.postgresql.PostgreSQLContainer` class with `@ServiceConnection` in `AbstractPostgresIT`.
- Checked root-cause `java.sql.SQLException#getSQLState()` (`"23P01"`) in `GistExclusionIT` so the PostgreSQL driver can stay strictly `runtime`-scoped in `pom.xml`.
- Running the live app + `scripts/demo.ps1` against PostgreSQL 17 in WSL Docker on a Windows host (`SE Asia Standard Time`, where `1970-01-01` carried a `UTC+8` offset) caught two real bugs that unit tests alone missed:
  1. `pgjdbc` + `hibernate.jdbc.time_zone: UTC` shifted PostgreSQL `TIME` columns (`08:30–17:30`) to `16:30–01:30`. Fixed permanently with `TimeZone.setDefault(TimeZone.getTimeZone("UTC"))` in `SchedulerApplication.main(...)`.
  2. PowerShell 5.1 coerced `[string]$Body = $null` to `""`, causing `Invoke-WebRequest` to fail on `GET` requests in `scripts/demo.ps1`. Fixed by attaching `ContentType` and `Body` only when `-not [string]::IsNullOrEmpty($Body)`.
- **Combined Verification**: **95/95 tests passing** (`88/88` Surefire `*Test` + `7/7` Failsafe PostgreSQL 17 Testcontainers `*IT` via WSL Docker) plus all `8/8` live `scripts/demo.ps1` steps.

---

## Commit History Structure

Work progressed in focused Conventional Commits from design to tested implementation:

```text
608ca3a docs(design): add system design document and rendered diagrams
ed207ce docs(docs): add agents engineering and commit conventions
a4efaec docs(design): add mapstruct and dependency policy conventions
d9b01a3 docs(design): mark system design document approved
6ff460e chore(scaffold): initialize java 25 spring boot 4 maven skeleton and flyway schema
28a0f9b feat(domain): implement time slot overlap and scarcity resource allocator
f7b0a86 feat(api): add rest controllers, mapstruct mapper and rfc 9457 handler
28ce99b feat(config): add observability middleware, docker setup and demo scripts
0f5d2a2 feat(service): implement availability, atomic booking and lifecycle services
1d7545c test(it): add postgresql gist exclusion and virtual-thread concurrency tests
```
