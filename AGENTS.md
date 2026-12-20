# AGENTS.md — Engineering, Coding & Commit Conventions

Authoritative guidelines for humans and AI agents working in this repository (`com.trietng.scheduler`, Scenario A: *The Unified Service Scheduler*). Architecture details live in `docs/SYSTEM_DESIGN.md`.

---

## 1. Architecture & KISS Principles

- **Architecture Style**: Classic Layered Spring Boot 4 application (`api` → `service` → `repository`, sharing `domain`) with a pure, framework-free scheduling core (`TimeSlot`, `BayType`, `ResourceAllocator`).
- **Root Package & Coordinates**: `com.trietng.scheduler` / Maven `<groupId>com.trietng</groupId>`.
- **Strict KISS / YAGNI**:
  - Keep the scheduler synchronous (REST + PostgreSQL ACID). Do **not** add an event bus, Transactional Outbox, Redis cache, separate `idempotency_records` table, `request_hash` column, authentication/security boilerplate, or duplicate DDD entity/domain mappers.
  - Keep JPA `@Entity` classes directly in `domain/`; isolate only the HTTP contract behind immutable `record` DTOs in `api/dto/`, mapped at compile time via **MapStruct** (`api/mapper/`).
  - Use concrete `@Service` classes directly—do **not** introduce redundant single-implementation `*Service` / `*ServiceImpl` pairs unless there are multiple real implementations.

---

## 2. Stack & Coding Conventions

- **Runtime & Build**: Java 25 (LTS) · Spring Boot 4.x (`spring.threads.virtual.enabled=true`) · Apache Maven via wrapper (`./mvnw` / `.\mvnw.cmd`).
- **Spring Boot 4 Starters**: Use modular Boot 4 starters (`spring-boot-starter-webmvc`, `spring-boot-starter-data-jpa`, `spring-boot-starter-flyway`, `spring-boot-starter-actuator`, `spring-boot-starter-webmvc-test`).
- **Java 25 Style**:
  - Plain Java 25 only (**no Lombok**).
  - Prefer immutable Java `record`s for DTOs (`api/dto/`) and value types (`TimeSlot`), mapped at the HTTP boundary using **MapStruct 1.6.x** (`componentModel = MappingConstants.ComponentModel.SPRING`, `unmappedTargetPolicy = ReportingPolicy.ERROR`).
  - Use single-constructor injection everywhere (no field `@Autowired`, no Lombok `@RequiredArgsConstructor`).
  - Keep methods small, focused, and null-safe (JSpecify `@Nullable` where optional; `Objects.requireNonNull` / Bean Validation at boundaries).
  - Use `java.time.Clock` (injected UTC clock) instead of calling `Instant.now()` directly so time-sensitive logic is deterministically testable.
- **Strict Dependency Policy (`pom.xml` owned by Phase 0 / Orchestrator)**:
  - **Allowed runtime**: `spring-boot-starter-webmvc`, `spring-boot-starter-data-jpa`, `spring-boot-starter-validation`, `spring-boot-starter-flyway`, `flyway-database-postgresql`, `postgresql`, `spring-boot-starter-actuator`, `micrometer-registry-prometheus`, Micrometer/OpenTelemetry tracing bridge, `springdoc-openapi-starter-webmvc-ui` (v3.x), `org.mapstruct:mapstruct` (+ `mapstruct-processor`), `spring-boot-docker-compose` (optional dev).
  - **Allowed test**: `spring-boot-starter-webmvc-test`, `spring-boot-starter-data-jpa-test`, `spring-boot-starter-test`, `spring-boot-testcontainers`, `testcontainers` (`postgresql`, `junit-jupiter`).
  - **Forbidden**: Lombok, H2, Spring Security, Guava, Apache Commons, ModelMapper/Dozer, and any unapproved `pom.xml` edits by implementation workers.
- **Database & Schema**:
  - All primary keys are `BIGINT GENERATED ALWAYS AS IDENTITY`.
  - All schema changes go through versioned Flyway SQL migrations (`src/main/resources/db/migration/V<n>__<description>.sql`); never enable Hibernate `ddl-auto=update`.
- **REST & Errors**:
  - Versioned prefix `/api/v1`.
  - Return **RFC 9457 `ProblemDetail`** (`application/problem+json`) with a machine-readable `errorCode` property for all 4xx/5xx responses.
  - Return `ETag: "<version>"` on appointment responses and honor optional `If-Match` on mutations.
- **Observability & Logging**:
  - Use Spring Boot 4 native structured logging (`logging.structured.format.console=ecs`).
  - Always clean up SLF4J `MDC` keys in a `finally` block (critical with virtual threads).
  - **Zero PII in logs**: log internal numeric IDs and outcome codes only—never customer names, emails, phone numbers, or full VINs.

---

## 3. Non-Negotiable Domain & Concurrency Invariants

1. **Server-Derived Duration & Half-Open Intervals**: Compute `end_time = start_time + serviceType.durationMinutes` server-side. Treat all intervals as half-open UTC `[start_time, end_time)` (`09:00–10:00` and `10:00–11:00` do **not** overlap).
2. **Dealership Operating Hours**: Validate `[start_time, end_time)` in the dealership's IANA timezone on the same business day within `[open_time, close_time]`, strictly in the future relative to `Clock`.
3. **Canonical Lock Order (Deadlock Prevention)**: Inside `@Transactional` booking, acquire `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) locks strictly in this order:
   `vehicle` → `service_bays (ORDER BY id ASC)` → `technicians (ORDER BY id ASC)`.
4. **Scarcity-Preserving Allocation**:
   - **Bay**: Exact `BayType` match first; `STANDARD` jobs may fall back to `HEAVY_DUTY`/`EV_EQUIPPED` (never `MOT_LANE`); tie-break by lowest `id`.
   - **Technician**: Qualified active technician with the fewest total qualifications first; tie-break by lowest `id`.
5. **Defense-in-Depth Integrity**:
   - Creation retries: nullable `UNIQUE (idempotency_key)` on `appointments`, comparing `(dealershipId, serviceTypeId, vehicle, startTime)` directly on key hit (`422` on mismatch).
   - Double-booking safety net: PostgreSQL `btree_gist` partial exclusion constraints (`WHERE status = 'CONFIRMED'`) on `service_bay_id`, `technician_id`, and `vehicle_id`.
   - Mutation safety: JPA `@Version` (`version BIGINT NOT NULL DEFAULT 0`) on `appointments`.

---

## 4. TDD & Verification Workflow

- **Strict Red → Green → Refactor** for all behavioral slices (domain rules, service orchestration, REST contracts):
  1. Write failing tests first from `docs/SYSTEM_DESIGN.md` invariants and observe failure (`Red`).
  2. Write minimal production code to pass (`Green`).
  3. Refactor cleanly while keeping tests green (`Refactor`).
- **Test Separation**:
  - `*Test.java` → Maven **Surefire** (`.\mvnw.cmd test`): fast unit & `@WebMvcTest` suites with **zero Docker dependency**.
  - `*IT.java` → Maven **Failsafe** (`.\mvnw.cmd verify`): real **PostgreSQL 17 Testcontainers** integration, `btree_gist` exclusion, and virtual-thread concurrency tests. Never substitute H2 for PostgreSQL `*IT` tests.

---

## 5. Git Commit Conventions (Conventional Commits)

Use **Conventional Commits**:

```text
<type>(<scope>): <imperative lowercase summary>
```

- **Rules**: Imperative present tense, lowercase summary, ≤ 72 characters, no trailing period, one logical change per commit.
- **Types**:
  - `feat` — new production functionality or API capability
  - `test` — adding or updating automated tests (unit, WebMVC, or `*IT`)
  - `fix` — bug fix or constraint correction
  - `refactor` — restructuring without behavior change (TDD Refactor step)
  - `docs` — documentation (`SYSTEM_DESIGN.md`, `README.md`, `AGENTS.md`, video guide)
  - `chore` / `build` — Maven/wrapper/Docker/Flyway scaffolding and tooling
- **Scopes**: `design`, `scaffold`, `domain`, `service`, `api`, `config`, `db`, `it`, `docker`, `docs`.
- **Examples**:
  - `docs(design): add system design document and rendered diagrams`
  - `chore(scaffold): initialize java 25 spring boot 4 maven skeleton`
  - `feat(domain): implement time slot overlap and scarcity allocator`
  - `feat(api): add rest controllers and rfc 9457 problem detail handler`
  - `test(it): add postgresql gist exclusion and virtual-thread race tests`
- **Never commit**: `target/`, IDE metadata (`.idea/`, `.vscode/`), local `.env` files, or temporary scratch files.
