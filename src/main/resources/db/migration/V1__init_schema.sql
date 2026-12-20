CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE dealerships (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code       VARCHAR(32)  NOT NULL UNIQUE,
    name       VARCHAR(120) NOT NULL,
    timezone   VARCHAR(64)  NOT NULL,
    open_time  TIME         NOT NULL,
    close_time TIME         NOT NULL,
    CONSTRAINT chk_dealerships_hours CHECK (close_time > open_time)
);

CREATE TABLE service_bays (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dealership_id BIGINT      NOT NULL REFERENCES dealerships (id),
    bay_number    VARCHAR(32) NOT NULL,
    bay_type      VARCHAR(32) NOT NULL,
    active        BOOLEAN     NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_service_bays_dealership_number UNIQUE (dealership_id, bay_number),
    CONSTRAINT chk_service_bays_type CHECK (bay_type IN ('STANDARD', 'HEAVY_DUTY', 'EV_EQUIPPED', 'MOT_LANE'))
);

CREATE TABLE technicians (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dealership_id BIGINT       NOT NULL REFERENCES dealerships (id),
    employee_code VARCHAR(32)  NOT NULL,
    full_name     VARCHAR(120) NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_technicians_dealership_code UNIQUE (dealership_id, employee_code)
);

CREATE TABLE technician_qualifications (
    technician_id      BIGINT      NOT NULL REFERENCES technicians (id) ON DELETE CASCADE,
    qualification_code VARCHAR(32) NOT NULL,
    PRIMARY KEY (technician_id, qualification_code),
    CONSTRAINT chk_tech_qual_code CHECK (qualification_code IN ('GENERAL_MECHANIC', 'BRAKE_SPECIALIST', 'EV_HIGH_VOLTAGE', 'MOT_TESTER'))
);

CREATE TABLE service_types (
    id                     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code                   VARCHAR(64)  NOT NULL UNIQUE,
    name                   VARCHAR(120) NOT NULL,
    duration_minutes       INT          NOT NULL,
    required_qualification VARCHAR(32)  NOT NULL,
    required_bay_type      VARCHAR(32)  NOT NULL,
    CONSTRAINT chk_service_types_duration CHECK (duration_minutes > 0),
    CONSTRAINT chk_service_types_qual CHECK (required_qualification IN ('GENERAL_MECHANIC', 'BRAKE_SPECIALIST', 'EV_HIGH_VOLTAGE', 'MOT_TESTER')),
    CONSTRAINT chk_service_types_bay CHECK (required_bay_type IN ('STANDARD', 'HEAVY_DUTY', 'EV_EQUIPPED', 'MOT_LANE'))
);

CREATE TABLE customers (
    id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    full_name VARCHAR(120) NOT NULL,
    email     VARCHAR(255) NOT NULL UNIQUE,
    phone     VARCHAR(40)
);

CREATE TABLE vehicles (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id BIGINT      NOT NULL REFERENCES customers (id),
    vin         VARCHAR(17) NOT NULL UNIQUE,
    make        VARCHAR(64) NOT NULL,
    model       VARCHAR(64) NOT NULL,
    model_year  INT         NOT NULL,
    CONSTRAINT chk_vehicles_model_year CHECK (model_year BETWEEN 1900 AND 2100)
);

CREATE TABLE appointments (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dealership_id   BIGINT      NOT NULL REFERENCES dealerships (id),
    customer_id     BIGINT      NOT NULL REFERENCES customers (id),
    vehicle_id      BIGINT      NOT NULL REFERENCES vehicles (id),
    service_type_id BIGINT      NOT NULL REFERENCES service_types (id),
    service_bay_id  BIGINT      NOT NULL REFERENCES service_bays (id),
    technician_id   BIGINT      NOT NULL REFERENCES technicians (id),
    start_time      TIMESTAMPTZ NOT NULL,
    end_time        TIMESTAMPTZ NOT NULL,
    status          VARCHAR(20) NOT NULL,
    idempotency_key VARCHAR(128) UNIQUE,
    version         BIGINT      NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_appointments_interval CHECK (end_time > start_time),
    CONSTRAINT chk_appointments_status CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    CONSTRAINT excl_appointments_bay_overlap
        EXCLUDE USING gist (
            service_bay_id WITH =,
            tstzrange(start_time, end_time, '[)') WITH &&
        ) WHERE (status = 'CONFIRMED'),
    CONSTRAINT excl_appointments_technician_overlap
        EXCLUDE USING gist (
            technician_id WITH =,
            tstzrange(start_time, end_time, '[)') WITH &&
        ) WHERE (status = 'CONFIRMED'),
    CONSTRAINT excl_appointments_vehicle_overlap
        EXCLUDE USING gist (
            vehicle_id WITH =,
            tstzrange(start_time, end_time, '[)') WITH &&
        ) WHERE (status = 'CONFIRMED')
);

CREATE INDEX idx_service_bays_dealership ON service_bays (dealership_id);
CREATE INDEX idx_technicians_dealership ON technicians (dealership_id);
CREATE INDEX idx_appointments_dealership_window
    ON appointments (dealership_id, start_time, end_time)
    WHERE status = 'CONFIRMED';
