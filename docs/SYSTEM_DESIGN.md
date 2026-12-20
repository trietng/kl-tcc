# System Design Document — Scenario A: The Unified Service Scheduler

| Metadata | Details |
| :--- | :--- |
| **Challenge Scenario** | Scenario A: The Unified Service Scheduler (Keyloop **Ownership** Domain) |
| **Service Layer (Part 2)** | **Backend** (RESTful API, PostgreSQL persistence, OpenAPI 3.1 contract & client test harness) |
| **Target Stack** | Java 25 (LTS) · Spring Boot 4.x (Virtual Threads) · Apache Maven (`mvnw`) · PostgreSQL 17 (Docker) |
| **Document Status** | Draft for Architecture Review (Design-First Gate prior to implementation) |

---

## 1. Executive Summary & Requirements

Automotive dealerships frequently manage workshop bookings through disconnected spreadsheets, phone logs, or legacy Dealer Management Systems (DMS) that verify bay capacity and technician skills manually. This creates double-bookings, under-utilized specialized bays (such as EV high-voltage bays), and poor customer visibility during the vehicle ownership lifecycle.

**The Unified Service Scheduler** replaces manual booking workflows with a strongly consistent, resource-constrained scheduling service.

### 1.1 Core Functional Requirements (Scenario A)
1. **Resource-Constrained Booking**: Accept appointment requests specifying a customer/vehicle, service type, dealership, and desired start time.
2. **Real-Time Availability Check**: Before confirming any booking, verify that **both** a compatible `ServiceBay` and an appropriately qualified `Technician` at that dealership are continuously available for the entire service duration.
3. **Confirmed Appointment Record**: Upon verification, atomically persist a confirmed `Appointment` associating the `Customer`, `Vehicle`, `Technician`, and `ServiceBay`.

### 1.2 Non-Functional Requirements (Build for the Future)
- **Strong Consistency (Zero Double-Booking)**: Under high concurrency, two overlapping confirmed appointments must *never* be assigned to the same `ServiceBay`, `Technician`, or `Vehicle`.
- **Low-Latency Interactive UX**: Availability lookups (`GET`) target **p95 < 100 ms**; atomic booking requests (`POST`) target **p95 < 250 ms** under normal dealership contention.
- **Multi-Dealership Scalability**: Stateless application tier capable of scaling horizontally across dealership groups without sticky sessions or in-memory scheduling locks.
- **Fault Tolerance & Idempotency**: Safe handling of client/network retries via `Idempotency-Key` semantics and clean operational readiness/liveness probes.
- **Production Observability**: First-class structured JSON logs, Prometheus metrics (RED + domain conflict telemetry), and OpenTelemetry trace propagation.

---

## 2. Domain Assumptions & Ambiguity Resolutions

In accordance with the assessment's guidance on real-world requirement ambiguity, the table below records every domain decision made for this design:

| Domain Area | Ambiguity in Prompt | Adopted Design Rule & Invariant |
| :--- | :--- | :--- |
| **Service Duration** | Prompt mentions "entire service duration" without specifying how duration is supplied. | Derived authoritatively server-side from `service_types.duration_minutes` (e.g., Oil & Filter Change = 60 min, Brake Service = 90 min, EV Battery Diagnostics = 120 min, Annual MOT = 60 min). `end_time = start_time + duration_minutes`. Clients cannot supply arbitrary durations. |
| **Time Intervals & Timezones** | Unclear whether adjacent bookings (e.g., `09:00–10:00` and `10:00–11:00`) overlap and how timezones behave. | All timestamps are persisted in **UTC** (`TIMESTAMPTZ`) as **half-open intervals `[start_time, end_time)`**. Back-to-back appointments touching at `10:00` do **not** overlap. Overlap predicate: `existing.start_time < req.end_time AND existing.end_time > req.start_time`. |
| **Dealership Operating Hours** | Prompt does not define business hours or past-date rules. | Each `Dealership` stores an IANA timezone (e.g., `Europe/London`) and daily operating window (`open_time`–`close_time`). Both `start_time` and computed `end_time` (converted to dealership local time) must fall on the same business day within `[open_time, close_time]` and strictly in the future relative to the server `Clock`. |
| **Technician Qualification** | Prompt requires a "qualified Technician" without defining the skill taxonomy. | Each `ServiceType` declares one required `QualificationCode` (e.g., `GENERAL_MECHANIC`, `BRAKE_SPECIALIST`, `EV_HIGH_VOLTAGE`, `MOT_TESTER`). A `Technician` belongs to one `Dealership`, must be `active = true`, and holds one or more qualifications (`technician_qualifications`). |
| **ServiceBay Compatibility** | Prompt requires a `ServiceBay` without specifying equipment constraints. | Each `ServiceBay` belongs to one `Dealership`, must be `active = true`, and has a `BayType` (`STANDARD`, `HEAVY_DUTY`, `EV_EQUIPPED`, `MOT_LANE`). Each `ServiceType` specifies its `required_bay_type`. Specialized bays (`HEAVY_DUTY`, `EV_EQUIPPED`) may accept `STANDARD` services as fallback capacity; specialized services require an exact compatible bay. |
| **Resource Allocation Heuristic** | When multiple bays or qualified technicians are free, which pair should be assigned? | **Scarcity-Preserving (Least-Versatile-First) Allocation**: Choose the compatible free bay with the lowest versatility rank (exact match `STANDARD` before fallback `EV_EQUIPPED`), and the qualified free technician with the fewest total qualifications (generalist before EV specialist), breaking ties deterministically by resource ID. This protects scarce EV/MOT capacity for specialized jobs. |
| **Vehicle Conflict Scope** | Can the same vehicle be booked twice simultaneously? | No. A `Vehicle` cannot physically be in two bays at once; overlapping `CONFIRMED` appointments for the same `vehicle_id` are rejected across all dealerships (`VEHICLE_ALREADY_BOOKED`). |
| **Customer & Vehicle Identity** | Unclear whether customers/vehicles are pre-registered or created at booking time. | Booking supports referencing seeded/existing `customerId` + `vehicleId` **or** providing inline customer contact details + normalized 17-character VIN (upserted atomically within the booking transaction). |
| **Idempotency & Retries** | Unclear how network timeouts / double-clicks should be handled. | `POST /api/v1/appointments` accepts an optional `Idempotency-Key` HTTP header stored directly on `appointments` via a nullable `UNIQUE (idempotency_key)` constraint (KISS—atomic with creation, no extra table or hash column). On a key hit, the service compares `(dealershipId, serviceTypeId, vehicle, startTime)` directly against the stored row: matching replays return the existing appointment; mismatches return `422 Unprocessable Entity`. |
| **Appointment Lifecycle & Updates** | Only confirmation is described; cancellation/concurrent edits are unspecified. | Statuses are `CONFIRMED` and `CANCELLED`. Updates/cancellations (`POST /api/v1/appointments/{id}/cancel`) use **optimistic locking** (`@Version` + HTTP `ETag`/`If-Match`) to prevent concurrent lost updates, immediately releasing bay, technician, and vehicle capacity upon cancellation while preserving audit history. |

---

## 3. System Architecture & Component Roles

### 3.1 Architecture Diagram

Following a **KISS (Keep It Simple, Stupid)** philosophy, the scheduler is intentionally designed as a **synchronous, strongly consistent monolith/service** rather than an event-driven architecture. The diagram below distinguishes the **Part 2 Implemented Service Scope** from the thin **Target Production Perimeter** (API Gateway & external telemetry backends).

```mermaid
flowchart LR
    subgraph Clients["Client Layer"]
        Portal["Customer Portal / Service Advisor UI (Target)"]
        Stub["Swagger UI / OpenAPI 3.1 & CLI Harness (Part 2 Stub)"]
    end

    subgraph Edge["Edge Layer (Target Production)"]
        GW["API Gateway (OAuth2/OIDC, TLS, Rate Limit)"]
    end

    subgraph Service["Unified Service Scheduler (Part 2 Implemented — Java 25 + Spring Boot 4 + Virtual Threads)"]
        API["REST API Layer (WebMVC, Bean Validation, RFC 9457 ProblemDetail, ETag)"]
        Avail["Availability Query Engine (Slot Computation & Capacity Check)"]
        Book["Atomic Booking & Lifecycle Service (Idempotency, Scarcity Pairing, Optimistic Lock)"]
        Repo["Persistence & Locking Layer (Spring Data JPA / JDBC + SELECT FOR UPDATE)"]
        Obs["Observability Middleware (Correlation Filter, Micrometer, OpenTelemetry)"]
    end

    subgraph Data["Persistence Layer (Part 2 Implemented — Docker PostgreSQL 17)"]
        PG[("PostgreSQL 17 (ACID + Flyway + btree_gist Exclusion Constraints)")]
    end

    subgraph Telemetry["Observability Backend (Target Production)"]
        Prom["Prometheus / Grafana"]
        Trace["OTel Collector / Tempo / Jaeger"]
        Logs["Centralized Log Store (ELK / Loki)"]
    end

    Portal --> GW
    GW --> API
    Stub --> API

    API --> Obs
    API --> Avail
    API --> Book
    Avail --> Repo
    Book --> Repo
    Repo --> PG

    Obs -.->|"/actuator/prometheus"| Prom
    Obs -.->|"OTLP Traces"| Trace
    Obs -.->|"ECS JSON stdout"| Logs
```

*Figure 1 — High-level System & Component Architecture distinguishing the Part 2 local implementation from the thin Target Production perimeter. Static image: `diagrams/01-system-architecture.png`.[^fig1]*

### 3.2 Component Role Matrix

| Component | Scope | Responsibility |
| :--- | :--- | :--- |
| **Swagger UI & CLI Test Harness** | Part 2 (Stub) | Replaces the frontend per Part 2 guidelines; provides interactive OpenAPI 3.1 documentation (`/swagger-ui/index.html`) and scripted HTTP scenarios (`scripts/demo.ps1`, `scripts/demo.sh`). |
| **API Gateway** | Target Production | Handles TLS termination, OAuth2/OIDC authentication (customer vs. dealership advisor scopes), per-client rate limiting, and routing. |
| **REST API Layer** | Part 2 (Implemented) | Spring WebMVC controllers (`@RestController`) running on Java 25 Virtual Threads; performs Jakarta Bean Validation, maps Java `record` DTOs, handles `ETag`/`If-Match` headers, and translates domain rejections into RFC 9457 `ProblemDetail` (`application/problem+json`). |
| **Availability Query Engine** | Part 2 (Implemented) | Read-optimized service evaluating dealership operating hours, active compatible bays, active qualified technicians, and existing confirmed appointments to return available start windows and capacity counts. |
| **Atomic Booking & Lifecycle Service** | Part 2 (Implemented) | Orchestrates the `@Transactional` booking workflow (idempotency check via `UNIQUE` key, operating-hours validation, deterministic resource locking, scarcity-preserving bay/technician pairing) and `@Version`-guarded cancellations. |
| **Persistence & Locking Layer** | Part 2 (Implemented) | Spring Data JPA / JDBC repositories backed by HikariCP and Flyway-managed PostgreSQL tables; executes deterministic `SELECT ... FOR UPDATE` queries and translates PostgreSQL `23P01` exclusion violations and optimistic locking conflicts cleanly. |
| **PostgreSQL 17 Database** | Part 2 (Implemented) | Single system of record storing reference entities and appointments, enforcing mathematical non-overlap via `btree_gist` exclusion constraints, creation deduplication via `UNIQUE (idempotency_key)`, and safe mutations via `version`. |
| **Observability Middleware** | Part 2 (Implemented) | Populates correlation IDs (`X-Request-ID`), emits Spring Boot 4 native ECS JSON logs, records Micrometer business/RED metrics, and wraps booking spans with `@Observed`. |

---

## 4. Data Model & Concurrency Safety

### 4.1 Entity-Relationship Diagram

```mermaid
erDiagram
    DEALERSHIPS {
        bigint id PK
        varchar code UK
        varchar name
        varchar timezone
        time open_time
        time close_time
    }

    SERVICE_BAYS {
        bigint id PK
        bigint dealership_id FK
        varchar bay_number
        varchar bay_type
        boolean active
    }

    TECHNICIANS {
        bigint id PK
        bigint dealership_id FK
        varchar employee_code
        varchar full_name
        boolean active
    }

    TECHNICIAN_QUALIFICATIONS {
        bigint technician_id PK,FK
        varchar qualification_code PK
    }

    SERVICE_TYPES {
        bigint id PK
        varchar code UK
        varchar name
        int duration_minutes
        varchar required_qualification
        varchar required_bay_type
    }

    CUSTOMERS {
        bigint id PK
        varchar full_name
        varchar email UK
        varchar phone
    }

    VEHICLES {
        bigint id PK
        bigint customer_id FK
        varchar vin UK
        varchar make
        varchar model
        int model_year
    }

    APPOINTMENTS {
        bigint id PK
        bigint dealership_id FK
        bigint customer_id FK
        bigint vehicle_id FK
        bigint service_type_id FK
        bigint service_bay_id FK
        bigint technician_id FK
        timestamptz start_time
        timestamptz end_time
        varchar status
        varchar idempotency_key UK
        bigint version
        timestamptz created_at
        timestamptz updated_at
    }

    DEALERSHIPS ||--o{ SERVICE_BAYS : "operates"
    DEALERSHIPS ||--o{ TECHNICIANS : "employs"
    DEALERSHIPS ||--o{ APPOINTMENTS : "hosts"
    TECHNICIANS ||--o{ TECHNICIAN_QUALIFICATIONS : "certified_in"
    SERVICE_TYPES ||--o{ APPOINTMENTS : "defines"
    CUSTOMERS ||--o{ VEHICLES : "owns"
    CUSTOMERS ||--o{ APPOINTMENTS : "books"
    VEHICLES ||--o{ APPOINTMENTS : "serviced_in"
    SERVICE_BAYS ||--o{ APPOINTMENTS : "allocated_to"
    TECHNICIANS ||--o{ APPOINTMENTS : "assigned_to"
```

*Figure 2 — Relational Data Model (PostgreSQL 17 schema using `BIGINT` identity keys, `UNIQUE (idempotency_key)`, and `@Version` optimistic locking). Static image: `diagrams/02-entity-relationship.png`.[^fig2]*

### 4.2 Right-Sized Concurrency Strategy

Rather than applying a one-size-fits-all locking model, each concurrency hazard uses the simplest PostgreSQL/JPA mechanism tailored to that operation:

| Operation | Hazard | Concurrency Mechanism |
| :--- | :--- | :--- |
| **Create Appointment (Retries)** | Duplicate bookings from client/network retries | Nullable **`UNIQUE (idempotency_key)`** directly on `appointments` (with direct booking-field comparison on replay) |
| **Create Appointment (Allocation)** | Concurrent requests racing for the last free bay/tech/vehicle (phantom inserts) | **Layer 1**: Deterministic `SELECT ... FOR UPDATE` row locking (`vehicle -> service_bays -> technicians`)<br>**Layer 2**: PostgreSQL **`btree_gist` partial exclusion constraints** |
| **Update / Cancel Appointment** | Concurrent advisors overwriting each other's edits (lost updates) | **Optimistic Locking** via JPA `@Version` (`version BIGINT NOT NULL DEFAULT 0`) + HTTP `ETag` / `If-Match` |

#### Resource Allocation: Two-Layer Double-Booking Prevention

Relying on a naive read-then-insert check fails under race conditions (two requests simultaneously observe Bay 1 as free and both commit). Optimistic locking on `appointments` alone cannot stop phantom inserts because conflicting rows do not exist yet. Our design enforces **defense-in-depth** across two layers:

##### Layer 1 — Deterministic Pessimistic Row Locking (Application Transaction)
Inside a single `@Transactional` booking call:
1. Lock the target `vehicle` row (`SELECT ... FOR UPDATE`) to serialize concurrent requests for the same car.
2. Lock candidate `service_bays` rows at the target dealership with `SELECT ... FOR UPDATE ORDER BY id ASC`.
3. Lock candidate qualified `technicians` rows at the target dealership with `SELECT ... FOR UPDATE ORDER BY id ASC`.

**Why lock in strict `(vehicle -> service_bays ORDER BY id -> technicians ORDER BY id)` order?**
- Acquiring locks in a global, deterministic canonical order eliminates circular wait conditions and prevents PostgreSQL deadlocks under concurrent bookings.
- Because the transaction holds row locks on the exact candidate resources before checking `appointments`, it can deterministically diagnose *which* resource was exhausted (`NO_COMPATIBLE_BAY_AVAILABLE` vs. `NO_QUALIFIED_TECHNICIAN_AVAILABLE` vs. `VEHICLE_ALREADY_BOOKED`) rather than surfacing an opaque database error.

##### Layer 2 — PostgreSQL `btree_gist` Exclusion Constraints (Database Engine Invariant)
Flyway migration `V1__init_schema.sql` enables `CREATE EXTENSION IF NOT EXISTS btree_gist;` and defines three partial GiST exclusion constraints directly on `appointments`:

```sql
-- 1. No two CONFIRMED appointments may overlap on the same ServiceBay
CONSTRAINT excl_appointments_bay_overlap
    EXCLUDE USING gist (
        service_bay_id WITH =,
        tstzrange(start_time, end_time, '[)') WITH &&
    ) WHERE (status = 'CONFIRMED'),

-- 2. No two CONFIRMED appointments may overlap for the same Technician
CONSTRAINT excl_appointments_technician_overlap
    EXCLUDE USING gist (
        technician_id WITH =,
        tstzrange(start_time, end_time, '[)') WITH &&
    ) WHERE (status = 'CONFIRMED'),

-- 3. No two CONFIRMED appointments may overlap for the same Vehicle
CONSTRAINT excl_appointments_vehicle_overlap
    EXCLUDE USING gist (
        vehicle_id WITH =,
        tstzrange(start_time, end_time, '[)') WITH &&
    ) WHERE (status = 'CONFIRMED')
```

- **Mathematical Guarantee**: Even if a future code path bypasses row locks or multiple service replicas run simultaneously, PostgreSQL rejects any overlapping `INSERT`/`UPDATE` atomically at the index level with SQLSTATE `23P01` (`exclusion_violation`).
- **Clean Cancellation Semantics**: Because the constraint is partial (`WHERE (status = 'CONFIRMED')`), cancelled appointments remain intact for audit/reporting without blocking subsequent bookings.
- **Additional Check Constraint**: `CHECK (end_time > start_time)` ensures zero-length or inverted time intervals can never be persisted.

#### Appointment Mutations: Lightweight Optimistic Locking (`@Version`)
- Every appointment carries a `version BIGINT NOT NULL DEFAULT 0` column managed via JPA `@Version` (and exposed as `version` + HTTP `ETag: "<version>"`).
- Although `CONFIRMED -> CANCELLED` is a one-way transition today, keeping `@Version` costs a single column and one annotation while immediately guarding concurrent cancellations and future `PATCH`/reschedule mutations (`UPDATE appointments SET ..., version = version + 1 WHERE id = ? AND version = ?`) with zero read-time database locks.
- Concurrent version mismatches throw `ObjectOptimisticLockingFailureException`, mapped cleanly to `409 Conflict` (or `412 Precondition Failed` on `If-Match` mismatch).

---

## 5. Data Flows & API Contract Overview

### 5.1 Flow 1 — Real-Time Availability Discovery

Clients query available booking slots for a given dealership, service type, and date before submitting a reservation.

```mermaid
sequenceDiagram
    autonumber
    participant Client as Client / Swagger UI
    participant API as AvailabilityController
    participant Avail as AvailabilityService
    participant DB as PostgreSQL 17

    Client->>API: GET /api/v1/dealerships/{id}/availability?serviceTypeId=...&date=2026-12-22
    API->>Avail: findAvailability(dealershipId, serviceTypeId, date)
    Avail->>DB: Fetch Dealership (timezone, hours) & ServiceType (duration, skill, bayType)
    DB-->>Avail: Dealership + ServiceType metadata
    Avail->>DB: Query active compatible ServiceBays & active qualified Technicians
    Avail->>DB: Query CONFIRMED Appointments overlapping target business day
    DB-->>Avail: Candidate resources + occupied intervals
    Note over Avail: Slide 30-min candidate slots across [open_time, close_time - duration]
    Note over Avail: Count free compatible bays and free qualified technicians per slot
    Avail-->>API: AvailabilityResponse (slots with availableBayCount & availableTechnicianCount)
    API-->>Client: 200 OK (application/json)
```

*Figure 3 — Real-Time Availability Discovery Sequence (`GET /api/v1/dealerships/{id}/availability`). Static image: `diagrams/03-availability-flow.png`.[^fig3]*

### 5.2 Flow 2 — Atomic Resource-Constrained Booking (Under Concurrency)

When a booking request arrives, the service validates inputs, checks creation idempotency directly against `appointments.idempotency_key`, acquires deterministic locks, pairs the least-versatile available bay and technician, and persists the appointment atomically.

```mermaid
sequenceDiagram
    autonumber
    participant Client as Client / Advisor UI
    participant API as AppointmentController
    participant Book as AppointmentBookingService
    participant DB as PostgreSQL 17

    Client->>API: POST /api/v1/appointments (optional Idempotency-Key)
    API->>API: Jakarta Bean Validation (VIN, dealershipId, serviceTypeId, startTime)
    API->>Book: bookAppointment(request, idempotencyKey)

    rect rgb(240, 246, 255)
        Note over Book,DB: Single @Transactional Boundary (Read Committed + Row Locks)
        opt Idempotency-Key present
            Book->>DB: SELECT * FROM appointments WHERE idempotency_key = ?
            alt Existing row matches booking fields (dealership, serviceType, vehicle, startTime)
                DB-->>Book: Existing Appointment
                Book-->>API: Idempotent Replay AppointmentResponse
                API-->>Client: 201 Created + ETag (Idempotent Replay)
            else Existing row has different booking fields
                Book-->>API: 422 Unprocessable Entity (IDEMPOTENCY_KEY_PAYLOAD_MISMATCH)
            end
        end

        Book->>DB: Load Dealership & ServiceType and compute endTime = startTime + duration
        Book->>Book: Validate future timestamp & Dealership local operating hours
        alt Outside operating hours or in the past
            Book-->>API: 422 Unprocessable Entity (OUTSIDE_OPERATING_HOURS / START_TIME_IN_PAST)
        end

        Book->>DB: Resolve/Upsert Customer & Vehicle and lock Vehicle row (FOR UPDATE)
        Book->>DB: Check overlapping CONFIRMED appointment for Vehicle
        alt Vehicle already booked
            Book-->>API: 409 Conflict (VEHICLE_ALREADY_BOOKED)
        end

        Book->>DB: Lock compatible active ServiceBays (FOR UPDATE ORDER BY id)
        Book->>DB: Lock qualified active Technicians (FOR UPDATE ORDER BY id)
        Book->>DB: Fetch CONFIRMED appointments overlapping [startTime, endTime)

        Note over Book: Filter busy bays and technicians, then pick least-versatile bay and fewest-skills tech

        alt No free compatible Bay
            Book-->>API: 409 Conflict (NO_COMPATIBLE_BAY_AVAILABLE)
        else No free qualified Technician
            Book-->>API: 409 Conflict (NO_QUALIFIED_TECHNICIAN_AVAILABLE)
        else Both resources free
            Book->>DB: INSERT INTO appointments (CONFIRMED, idempotency_key, version=0)
            DB-->>Book: Commit Transaction (guarded by GiST + UNIQUE constraints)
            Book-->>API: Confirmed AppointmentResponse
            API-->>Client: 201 Created + Location + ETag headers
        end
    end
```

*Figure 4 — Atomic Resource-Constrained Booking Sequence (`POST /api/v1/appointments`) showing idempotency replay, deterministic lock ordering, scarcity-preserving selection, and GiST safety net. Static image: `diagrams/04-booking-concurrency-flow.png`.[^fig4]*

### 5.3 REST API Contract Summary (`/api/v1`)

| Method & Path | Purpose | Key Status Codes |
| :--- | :--- | :--- |
| `GET /api/v1/dealerships` | List dealerships with operating hours, bays, and technicians | `200 OK` |
| `GET /api/v1/service-types` | List service catalog (duration, required skill, compatible bay type) | `200 OK` |
| `GET /api/v1/dealerships/{dealershipId}/availability` | Query available time slots for a `serviceTypeId` and `date` (or verify a specific `startTime`) | `200 OK`, `404 Not Found` |
| `POST /api/v1/appointments` | Real-time availability check + atomic booking (supports `Idempotency-Key` header; returns `ETag`) | `201 Created`, `400 Bad Request`, `404 Not Found`, `409 Conflict`, `422 Unprocessable Entity` |
| `GET /api/v1/appointments` | List/filter appointments (`dealershipId`, `date`, `vin`, `status`) | `200 OK` |
| `GET /api/v1/appointments/{appointmentId}` | Fetch a specific appointment record with `ETag` (`version`), customer, vehicle, bay & tech details | `200 OK`, `404 Not Found` |
| `POST /api/v1/appointments/{appointmentId}/cancel` | Cancel a confirmed appointment (optimistically locked via `@Version` + optional `If-Match`) and free its resources | `200 OK`, `404 Not Found`, `409 Conflict`, `412 Precondition Failed` |
| `GET /swagger-ui/index.html` & `/v3/api-docs` | Interactive OpenAPI 3.1 client stub & machine-readable schema | `200 OK` |
| `GET /actuator/health` & `/actuator/prometheus` | Liveness/readiness probes and Prometheus metrics scrape endpoint | `200 OK` |

All error responses adhere to **RFC 9457 (`application/problem+json`)** with a machine-readable `errorCode` extension property (e.g., `NO_COMPATIBLE_BAY_AVAILABLE`, `NO_QUALIFIED_TECHNICIAN_AVAILABLE`, `VEHICLE_ALREADY_BOOKED`, `OUTSIDE_OPERATING_HOURS`).

---

## 6. Technology Choices & Trade-Off Justifications

| Decision | Choice | Justification | Alternatives Considered & Trade-Offs |
| :--- | :--- | :--- | :--- |
| **Architecture Style** | **Synchronous REST + ACID DB (KISS)** | Real-time availability verification and immediate confirmation require synchronous strong consistency. Keeping the system lean avoids unnecessary moving parts while keeping every core invariant ironclad. | **Event-Driven Core Booking** adds eventual consistency, client polling/WebSockets, and compensating failure flows without solving any actual Scenario A requirement. |
| **Primary Keys** | **`BIGINT GENERATED ALWAYS AS IDENTITY`** | 8-byte strictly monotonic keys eliminate B-tree page splits, shrink foreign keys and GiST exclusion index entries, and simplify API debugging/demos (`/dealerships/1/availability`). | **UUIDv4** doubles key size (16 bytes) and fragments B-tree indexes. **Public Enumeration Risk** of sequential IDs is mitigated in production via OAuth2 ownership enforcement (and optional opaque public booking references). |
| **Idempotency & Mutation Safety** | **`UNIQUE (idempotency_key)` + `@Version` Optimistic Locking** | Because incremental PKs are server-assigned, a nullable `UNIQUE (idempotency_key)` on `appointments` deduplicates client creation retries atomically with zero extra tables or hash columns (mismatch detection compares core booking fields directly against the stored row); lightweight JPA `@Version` + `ETag`/`If-Match` prevents lost updates on cancellations and future reschedules. | **Dedicated `idempotency_records` JSONB table** (or a separate `request_hash` column) adds extra schema and hashing overhead that is unnecessary when the appointment row already holds the canonical booking fields. |
| **Service Layer** | **Backend Service** (+ OpenAPI/CLI stub) | Scenario A's core complexity is transactional interval conflict resolution, skill/bay pairing, and concurrency safety—inherently backend responsibilities. | **Frontend with mocked API** would showcase UI polish but cannot prove real transactional persistence or race-condition safety. |
| **Language & Concurrency** | **Java 25 (LTS) + Virtual Threads** (`spring.threads.virtual.enabled=true`) | Scheduling traffic is I/O-bound (PostgreSQL queries & row-lock waits). Virtual threads provide reactive-grade concurrency with simple, debuggable imperative `@Transactional` code. Java 25 includes **JEP 491** (pinning-free `synchronized` blocks on virtual threads), compact object headers, `record` DTOs, and sealed-interface pattern matching for domain outcomes. | **Spring WebFlux (Reactive)** increases debugging/stacktrace complexity and sacrifices mature JDBC/JPA ecosystem ergonomics. **Traditional OS platform threads** waste memory and hit thread-pool exhaustion earlier under lock wait spikes. |
| **Framework** | **Spring Boot 4.x** (Spring Framework 7, Jakarta EE 11) | Modular starters (`spring-boot-starter-webmvc`, `spring-boot-starter-data-jpa`, `spring-boot-starter-flyway`, `spring-boot-starter-actuator`) minimize dependency bloat; JSpecify null-safety annotations; first-class RFC 9457 `ProblemDetail`, native structured logging (ECS JSON), Docker Compose integration, and Testcontainers `@ServiceConnection`. | **Quarkus / Micronaut** have fast startup, but Spring Boot is the dominant enterprise Java ecosystem with seamless enterprise observability and database tooling. |
| **Primary Database** | **PostgreSQL 17** (Docker Compose locally) | Strict ACID transactions, row-level `SELECT FOR UPDATE`, native `TIMESTAMPTZ` / `tstzrange`, and **`btree_gist` partial exclusion constraints** mathematically enforce non-overlapping bookings inside the DB engine while keeping Java domain/service code vendor-neutral (Spring wraps `23P01` as standard `DataIntegrityViolationException`). | **PostgreSQL DDL Lock-In Trade-Off**: `btree_gist` / `EXCLUDE USING gist` couples `V1__init_schema.sql` to PostgreSQL (precluding H2 in-memory tests—addressed via Testcontainers). This is an intentional trade-off: real services rarely swap RDBMS vendors, whereas database-enforced interval integrity eliminates entire classes of double-booking bugs. **NoSQL / Redis-only locks** lack ACID multi-entity interval guarantees. |
| **Schema Management** | **Flyway** (`spring-boot-starter-flyway`) | Deterministic, versioned SQL migrations (`V1__init_schema.sql`, `V2__seed_reference_data.sql`) give exact control over PostgreSQL-specific DDL (`btree_gist`, partial exclusion constraints) rather than relying on ORM auto-DDL. | **Hibernate `ddl-auto=update`** cannot manage PostgreSQL extensions, exclusion constraints, or repeatable production rollbacks safely. |
| **DTO Mapping** | **MapStruct 1.6.x** (`componentModel = "spring"`) | Generates compile-time, zero-reflection, type-safe mappers between `domain/` JPA entities and `api/dto/` immutable Java `record`s (`unmappedTargetPolicy = ERROR`), catching contract drift at compile time without reflection overhead. | **Reflection mappers (ModelMapper / Dozer)** add runtime overhead and fail only at runtime; **hand-written mappers** work for small APIs, whereas MapStruct scales cleanly as DTO fields evolve. (Used strictly at the `api/dto` HTTP boundary—no duplicate internal DDD entity/domain mappers.) |
| **API Style & Contract** | **REST + OpenAPI 3.1 (`springdoc-openapi` v3.x) + RFC 9457 `ProblemDetail`** | Universal HTTP/JSON ergonomics for dealership portals, Swagger UI, and CLI test harnesses; code-derived OpenAPI 3.1 prevents spec-to-code drift; RFC 9457 gives standardized, machine-readable conflict payloads (`errorCode`). | **GraphQL** adds query-planning overhead unnecessary for well-defined booking workflows; **gRPC** suits internal binary service RPCs rather than browser/partner APIs; **YAML-first codegen** adds extra build/maintenance friction for a single service. |
| **Observability Tooling** | **Actuator + Micrometer (Prometheus) + OpenTelemetry + Native ECS JSON Logging** | Open, vendor-neutral telemetry standards wired natively into Spring Boot 4 (`@Observed`, `/actuator/prometheus`, `logging.structured.format.console=ecs`) with zero custom Logback XML or vendor lock-in. | **Vendor-specific APM SDKs (Datadog / New Relic)** lock instrumentation to one platform; **custom Logback JSON appenders** add avoidable dependency and configuration maintenance. |
| **Containerization** | **Docker Compose (`spring-boot-docker-compose`) + Multi-Stage `Dockerfile` (Eclipse Temurin 25)** | Guarantees identical PostgreSQL 17 behavior (`btree_gist` included) across local development (`compose.yaml`), CI/automated tests (`Testcontainers`), and reviewer machines with one-command startup. | **Locally installed PostgreSQL** causes version/extension drift across machines and adds manual setup friction for reviewers. |
| **Build & Testing** | **Apache Maven (`mvnw` / `mvnw.cmd`) + JUnit 5 + Testcontainers (TDD)** | Maven Wrapper guarantees identical Maven builds without requiring reviewers to install Maven locally. Separating **Surefire** (`*Test` fast unit & `@WebMvcTest` suites, zero Docker) from **Failsafe** (`*IT` real PostgreSQL 17 Testcontainers integration & virtual-thread concurrency tests) powers fast local **Red → Green → Refactor** TDD cycles while proving real Postgres constraints in CI. | **Gradle** offers concise DSLs but adds Groovy/Kotlin build-script overhead; Maven's declarative `pom.xml` is universally familiar for reviewers. **H2 in-memory DB** cannot validate PostgreSQL `btree_gist` exclusion constraints or locking behavior accurately. |

---

## 7. Build for the Future: Scalability, Performance, Reliability & Maintainability

### 7.1 Scalability & Performance
- **Stateless Horizontal Scaling**: No booking state or lock is held in JVM memory. Multiple replicas behind a load balancer coordinate cleanly through PostgreSQL row locks and GiST constraints.
- **Virtual Threads + Connection Pool Guardrail**: While virtual threads allow thousands of concurrent HTTP requests cheaply, PostgreSQL performs best with a bounded pool of active connections. We configure **HikariCP** deliberately (e.g., `maximum-pool-size: 20–30` per instance) so virtual threads queue cleanly on connection acquisition instead of overwhelming PostgreSQL with hundreds of backend processes.
- **Read/Write Separation (Target Scale)**: Availability queries (`GET /availability`) typically outnumber booking writes (`POST /appointments`) by 10:1–50:1. At Keyloop multi-dealer scale, availability reads can be routed to PostgreSQL read replicas or cached briefly (e.g., 15–30s TTL in Redis invalidated on booking events), while `POST /appointments` always executes against the primary writer for strict consistency.
- **Enterprise Sharding / Partitioning**: Dealerships are naturally isolated scheduling domains (bays and technicians belong to a single dealership). As appointment volume grows into tens of millions of rows, `appointments` can be range-partitioned by `start_time` (monthly) or sharded by `dealership_id` with minimal cross-shard coordination (only global vehicle-overlap checks would query an index service).

### 7.2 Reliability, Resilience & Deliberately Deferred Evolution (KISS)
- **Idempotent Creations & Optimistic Mutations**: `UNIQUE (idempotency_key)` guarantees safe creation retries, while `@Version` + `ETag`/`If-Match` protects concurrent cancellations/updates against lost updates.
- **Health Probes**: Spring Boot Actuator exposes Kubernetes-ready `/actuator/health/liveness` and `/actuator/health/readiness` (verifying PostgreSQL connectivity) so orchestrators automatically stop routing traffic to unhealthy pods.
- **Deferred Extensions (Build When Needed, Not Before)**: Because keeping the architecture lean makes it faster to understand, verify, and evolve, the following patterns are intentionally deferred until concrete production triggers appear:
  - *Asynchronous Downstream Integration*: When external SMS/email notifications or legacy dealership DMS synchronization are added, introduce a **Transactional Outbox** table + relay publishing `AppointmentConfirmed`/`AppointmentCancelled` events to Kafka/SQS—keeping the core booking path synchronous while decoupling slow external side effects.
  - *Dedicated TTL Idempotency Store*: If future endpoints require verbatim caching of non-2xx responses or multi-endpoint retry replay, extract a dedicated `idempotency_records` table with automated 24-hour TTL pruning.
  - *Opaque Public Reference Codes*: Because internal primary keys are sequential `BIGINT` values, production customer-facing endpoints should enforce strict OAuth2 ownership checks at the API Gateway/service layer and optionally expose an opaque booking reference (e.g., `APT-9X4K2M`) to prevent sequential ID enumeration.

### 7.3 Maintainability & Test-Driven Development (TDD)
- **Layered Architecture with a Pure Functional Core**: Core scheduling rules (`TimeSlot`, `BayType`, scarcity-preserving `ResourceAllocator`) live in framework-free Java classes inside a lean layered Spring Boot structure (`api` → `service` → `repository`, sharing `domain`), avoiding full tactical DDD mapper/port ceremony while keeping domain logic trivial to unit-test.
- **Explicit Domain Contracts**: Immutable Java `record` DTOs mapped at compile time via **MapStruct** (`unmappedTargetPolicy = ERROR`), Bean Validation constraints, RFC 9457 `ProblemDetail` error codes, and auto-generated OpenAPI 3.1 specs keep API consumers decoupled from internal entity changes.
- **Test-Driven Development (Red → Green → Refactor) Across Four Layers**: Implementation is driven test-first from the invariants defined in this document, keeping fast feedback loops separated from Docker-backed verification:
  1. *Pure Domain Unit Tests (`*Test`, Surefire)*: Half-open `[start, end)` overlap math, IANA timezone/DST operating hours, `BayType` fallback matrix, and scarcity-preserving resource selection.
  2. *Service Orchestration Unit Tests (`*Test`, Surefire + Mockito)*: Server-derived durations, canonical lock order (`vehicle → service_bays → technicians`), `Idempotency-Key` replay/mismatch, `@Version` cancellation, and Layer-2 conflict mapping.
  3. *REST API Contract Tests (`*Test`, Surefire + `@WebMvcTest`)*: HTTP `201` / `Location` / `ETag`, Bean Validation `400`, RFC 9457 `ProblemDetail` (`409` / `422` / `412` / `404`), and `X-Request-ID` propagation.
  4. *PostgreSQL 17 Integration & Concurrency Tests (`*IT`, Failsafe + Testcontainers)*: End-to-end Flyway booking/cancellation flows, direct DB-level `btree_gist` exclusion constraint proofs, real `@Version` optimistic lock conflicts, and a multi-virtual-thread race test asserting zero double-bookings under contention.

---

## 8. Observability Strategy

Observability is designed around the three pillars—**Structured Logging**, **Metrics**, and **Distributed Tracing**—implemented cleanly using Spring Boot 4 and Micrometer conventions.

### 8.1 Structured Logging
- Configured via Spring Boot 4's native structured logging (`logging.structured.format.console=ecs`) so container platforms ingest JSON logs directly from `stdout` without custom logback XML.
- Every incoming request passes through a correlation filter that honors or generates `X-Request-ID` and attaches MDC fields (`requestId`, `traceId`, `spanId`, `dealershipId`, `serviceTypeId`).
- **PII Minimization Policy**: Logs record internal numeric IDs (`customerId`, `vehicleId`, `appointmentId`) and booking outcomes (`CONFIRMED`, `NO_QUALIFIED_TECHNICIAN_AVAILABLE`), never raw customer names, emails, phone numbers, or full VINs.

### 8.2 Metrics (Micrometer + Prometheus)
Exposed at `/actuator/prometheus`:
- **RED & Runtime Metrics (Built-in)**: HTTP request rate, error rate, and latency histograms (`http.server.requests`), JVM memory/GC/virtual-thread metrics, and HikariCP connection pool saturation (`hikaricp.connections.active`, `hikaricp.connections.pending`, `hikaricp.connections.acquire`).
- **Custom Business & Scheduling Metrics**:
  - `scheduler.booking.requests.total` (Counter, tags: `outcome=confirmed|conflict|validation_error|idempotent_replay`, `dealership_code`)
  - `scheduler.booking.conflicts.total` (Counter, tags: `reason=no_bay|no_technician|vehicle_busy|exclusion_violation`)
  - `scheduler.allocation.duration` (Timer, tracks end-to-end lock acquisition + resource selection + commit latency)
  - `scheduler.availability.lookup.duration` (Timer, tracks availability slot computation latency)

### 8.3 Distributed Tracing
- Uses **Micrometer Tracing** with the **OpenTelemetry** bridge so W3C `traceparent` headers propagate seamlessly from API Gateway -> Scheduler -> JDBC/PostgreSQL queries.
- Key service methods (`AvailabilityService.findAvailability`, `AppointmentBookingService.bookAppointment`) are annotated with `@Observed` to produce fine-grained spans isolating lock wait time vs. domain evaluation vs. SQL commit time.

### 8.4 Target SLOs & Actionable Alerts

| Signal | Threshold / Trigger | Operational Meaning & Action |
| :--- | :--- | :--- |
| **PostgreSQL `23P01` Exclusion Violations** | `scheduler.booking.conflicts{reason="exclusion_violation"} > 0` sustained | Indicates Layer-1 row locking was bypassed or raced unexpectedly; trigger immediate engineering investigation while Layer-2 protects data integrity. |
| **Booking Latency SLO** | `p99(scheduler.allocation.duration) > 500ms` for 5 min | Signals lock contention on a hot dealership or slow PostgreSQL queries; inspect slow query plans and lock waits. |
| **HikariCP Pool Saturation** | `hikaricp.connections.pending > 0` for 2 min | Virtual threads are queuing for DB connections; tune pool size, investigate long-running transactions, or offload read traffic. |
| **High Resource Exhaustion Rate** | `conflict` ratio (`no_bay` or `no_technician`) spikes unexpectedly | Business signal to dealership operations (e.g., EV technician shortage or bay outage) rather than an infrastructure fault. |

---

## 9. GenAI Collaboration in the Design Phase

In keeping with Keyloop's emphasis on strategically directing, validating, and taking ownership of AI-assisted engineering, GenAI was used as an **active architectural collaborator**—not an autopilot—during this design phase:

### 9.1 Human Direction & Constraints
- **Process Discipline**: Rather than allowing the AI to jump straight from the PDF prompt into code generation, I enforced an explicit **design-first review gate**—rejecting an initial bundled implementation plan and directing the AI to produce a dedicated plan for `docs/SYSTEM_DESIGN.md` first so every architectural trade-off could be scrutinized before scaffolding code.
- **Stack & Layer Ownership**: I evaluated the scenario requirements and explicitly chose the **Backend** layer with **Java 25**, **Spring Boot 4 (Virtual Threads enabled)**, **Apache Maven**, and **PostgreSQL in Docker** to match modern enterprise JVM architecture and test real relational concurrency rather than an in-memory or embedded database.

### 9.2 How GenAI Accelerated Design Exploration
- **Surfacing & Structuring Ambiguities**: Prompted the AI to enumerate real-world dealership booking ambiguities (half-open interval boundaries, IANA dealership timezones, scarcity-preserving bay/technician pairing so routine services don't starve EV capacity, and vehicle cross-dealership overlaps) and formalize them as explicit invariants.
- **Deepening Concurrency & Database Safety**: Collaborated with the AI to evaluate application-level locking vs. database-level guarantees, converging on a two-layer defense: canonical-order `SELECT ... FOR UPDATE` row locking paired with PostgreSQL `btree_gist` partial exclusion constraints.
- **Ecosystem Verification**: Used the AI (backed by web documentation checks) to verify Spring Boot 4's modular starter naming (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `spring-boot-starter-webmvc-test`), Java 25 virtual-thread compatibility (JEP 491), and `springdoc-openapi` v3.x compatibility.

### 9.3 Critical Verification, KISS Discipline & Ownership
- **Resisting AI-Driven Over-Engineering (KISS as an AI-Era Principle)**: AI assistants naturally gravitate toward "resume-driven" or speculative enterprise architectures—in earlier drafts, the AI included a Transactional Outbox / Event Bus subsystem in the main architecture diagram and a separate Stripe-style JSONB `idempotency_records` table. I explicitly challenged both, asking whether event-driven architecture was overkill and why a dedicated idempotency table was needed over a `UNIQUE` key + `@Version` optimistic locking.
- **Why Lean Wins With AI in the Workflow**: When GenAI is part of the engineering workflow, the cost of refactoring and incrementally adding infrastructure later is dramatically lower than in traditional development. Prematurely over-engineering upfront only increases cognitive load, verification surface area, and defect risk. Keeping the system lean today—rock-solid on core ACID/GiST invariants, `UNIQUE (idempotency_key)` for creation, and `@Version` for updates—and evolving iteratively as real requirements emerge is a deliberate architectural strategy.
- **TDD as an AI Verification Harness**: Pairing **Red → Green → Refactor** TDD with AI-assisted coding turns the invariants in this System Design Document into executable specifications *before* production code is generated. Writing failing tests first prevents AI confirmation bias (where an AI generates tests that merely mirror bugs in its own implementation) and forces minimal, KISS production code to make each slice pass.
- **Interrogating Non-Obvious Mechanisms**: Before approving any AI-proposed mechanism—such as PostgreSQL **GiST exclusion constraints**, **Apache Maven Wrapper (`mvnw`)**, incremental `BIGINT` PKs vs. `UUID`, `@Version` alongside `idempotency_key`, and a redundant `request_hash` column (which we dropped in favor of comparing core booking fields directly)—I questioned *how* each works under the hood and whether it earned its complexity, ensuring genuine ownership of every technical decision in this document.

---

## Footnotes (Rendered Diagram Fallbacks)

[^fig1]: Rendered PNG fallback for Figure 1 (System & Component Architecture): [diagrams/01-system-architecture.png](diagrams/01-system-architecture.png)
[^fig2]: Rendered PNG fallback for Figure 2 (Relational Data Model): [diagrams/02-entity-relationship.png](diagrams/02-entity-relationship.png)
[^fig3]: Rendered PNG fallback for Figure 3 (Real-Time Availability Discovery Sequence): [diagrams/03-availability-flow.png](diagrams/03-availability-flow.png)
[^fig4]: Rendered PNG fallback for Figure 4 (Atomic Resource-Constrained Booking Sequence): [diagrams/04-booking-concurrency-flow.png](diagrams/04-booking-concurrency-flow.png)
