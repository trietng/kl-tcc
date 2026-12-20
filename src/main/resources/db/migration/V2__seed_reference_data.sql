-- Reference Dealerships
INSERT INTO dealerships (code, name, timezone, open_time, close_time) VALUES
    ('LON-CENTRAL', 'Keyloop London Central', 'Europe/London', '08:00', '18:00'),
    ('MAN-NORTH',   'Manchester North Workshop', 'Europe/London', '08:30', '17:30');

-- Service Bays: London Central (4 bays across all types)
INSERT INTO service_bays (dealership_id, bay_number, bay_type, active)
SELECT d.id, b.bay_number, b.bay_type, TRUE
FROM dealerships d
CROSS JOIN (VALUES
    ('BAY-1', 'STANDARD'),
    ('BAY-2', 'HEAVY_DUTY'),
    ('BAY-3', 'EV_EQUIPPED'),
    ('BAY-4', 'MOT_LANE')
) AS b(bay_number, bay_type)
WHERE d.code = 'LON-CENTRAL';

-- Service Bays: Manchester North (2 bays: 1 STANDARD, 1 EV_EQUIPPED — ideal for scarcity & concurrency demos)
INSERT INTO service_bays (dealership_id, bay_number, bay_type, active)
SELECT d.id, b.bay_number, b.bay_type, TRUE
FROM dealerships d
CROSS JOIN (VALUES
    ('BAY-1', 'STANDARD'),
    ('BAY-2', 'EV_EQUIPPED')
) AS b(bay_number, bay_type)
WHERE d.code = 'MAN-NORTH';

-- Technicians: London Central (4 technicians with varying versatility)
INSERT INTO technicians (dealership_id, employee_code, full_name, active)
SELECT d.id, t.code, t.name, TRUE
FROM dealerships d
CROSS JOIN (VALUES
    ('TECH-LON-01', 'Alice Patel'),
    ('TECH-LON-02', 'Ben Carter'),
    ('TECH-LON-03', 'Chloe Evans'),
    ('TECH-LON-04', 'David Hughes')
) AS t(code, name)
WHERE d.code = 'LON-CENTRAL';

-- Technicians: Manchester North (2 technicians: 1 generalist, 1 EV specialist)
INSERT INTO technicians (dealership_id, employee_code, full_name, active)
SELECT d.id, t.code, t.name, TRUE
FROM dealerships d
CROSS JOIN (VALUES
    ('TECH-MAN-01', 'Emma Wright'),
    ('TECH-MAN-02', 'Frank Novak')
) AS t(code, name)
WHERE d.code = 'MAN-NORTH';

-- Technician Qualifications
INSERT INTO technician_qualifications (technician_id, qualification_code)
SELECT t.id, q.code
FROM technicians t
JOIN (VALUES
    ('TECH-LON-01', 'GENERAL_MECHANIC'),
    ('TECH-LON-02', 'GENERAL_MECHANIC'),
    ('TECH-LON-02', 'BRAKE_SPECIALIST'),
    ('TECH-LON-03', 'GENERAL_MECHANIC'),
    ('TECH-LON-03', 'EV_HIGH_VOLTAGE'),
    ('TECH-LON-04', 'GENERAL_MECHANIC'),
    ('TECH-LON-04', 'BRAKE_SPECIALIST'),
    ('TECH-LON-04', 'EV_HIGH_VOLTAGE'),
    ('TECH-LON-04', 'MOT_TESTER'),
    ('TECH-MAN-01', 'GENERAL_MECHANIC'),
    ('TECH-MAN-02', 'GENERAL_MECHANIC'),
    ('TECH-MAN-02', 'EV_HIGH_VOLTAGE')
) AS q(emp_code, code) ON t.employee_code = q.emp_code;

-- Service Types Catalog
INSERT INTO service_types (code, name, duration_minutes, required_qualification, required_bay_type) VALUES
    ('OIL_CHANGE',      'Oil & Filter Change',           60,  'GENERAL_MECHANIC', 'STANDARD'),
    ('BRAKE_SERVICE',   'Brake Pad & Disc Service',      90,  'BRAKE_SPECIALIST', 'HEAVY_DUTY'),
    ('EV_BATTERY_DIAG', 'High-Voltage EV Diagnostics',   120, 'EV_HIGH_VOLTAGE',  'EV_EQUIPPED'),
    ('ANNUAL_MOT',      'Annual MOT Safety Inspection',  60,  'MOT_TESTER',       'MOT_LANE');

-- Sample Customers
INSERT INTO customers (full_name, email, phone) VALUES
    ('Oliver Grant',  'oliver.grant@example.com',  '+442079460101'),
    ('Sophia Martin', 'sophia.martin@example.com', '+442079460202');

-- Sample Vehicles
INSERT INTO vehicles (customer_id, vin, make, model, model_year)
SELECT c.id, v.vin, v.make, v.model, v.model_year
FROM customers c
JOIN (VALUES
    ('oliver.grant@example.com',  'WVWZZZ1KZAW123456', 'Volkswagen', 'Golf',    2022),
    ('sophia.martin@example.com', '5YJ3E1EA7LF987654', 'Tesla',      'Model 3', 2024)
) AS v(email, vin, make, model, model_year) ON c.email = v.email;
