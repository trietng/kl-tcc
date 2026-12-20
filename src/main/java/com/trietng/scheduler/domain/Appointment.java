package com.trietng.scheduler.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

@Entity
@Table(name = "appointments")
public class Appointment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dealership_id", nullable = false)
    private Dealership dealership;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "vehicle_id", nullable = false)
    private Vehicle vehicle;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_type_id", nullable = false)
    private ServiceType serviceType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_bay_id", nullable = false)
    private ServiceBay serviceBay;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "technician_id", nullable = false)
    private Technician technician;

    @Column(name = "start_time", nullable = false)
    private Instant startTime;

    @Column(name = "end_time", nullable = false)
    private Instant endTime;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AppointmentStatus status;

    @Nullable
    @Column(name = "idempotency_key", unique = true, length = 128)
    private String idempotencyKey;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Appointment() {
    }

    public Appointment(
            Dealership dealership,
            Customer customer,
            Vehicle vehicle,
            ServiceType serviceType,
            ServiceBay serviceBay,
            Technician technician,
            Instant startTime,
            Instant endTime,
            @Nullable String idempotencyKey,
            Instant now) {
        this.dealership = dealership;
        this.customer = customer;
        this.vehicle = vehicle;
        this.serviceType = serviceType;
        this.serviceBay = serviceBay;
        this.technician = technician;
        this.startTime = startTime;
        this.endTime = endTime;
        this.status = AppointmentStatus.CONFIRMED;
        this.idempotencyKey = idempotencyKey;
        this.version = 0L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Appointment(
            Long id,
            Dealership dealership,
            Customer customer,
            Vehicle vehicle,
            ServiceType serviceType,
            ServiceBay serviceBay,
            Technician technician,
            Instant startTime,
            Instant endTime,
            AppointmentStatus status,
            @Nullable String idempotencyKey,
            Long version,
            Instant createdAt,
            Instant updatedAt) {
        this.id = id;
        this.dealership = dealership;
        this.customer = customer;
        this.vehicle = vehicle;
        this.serviceType = serviceType;
        this.serviceBay = serviceBay;
        this.technician = technician;
        this.startTime = startTime;
        this.endTime = endTime;
        this.status = status;
        this.idempotencyKey = idempotencyKey;
        this.version = version;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public void cancel(Instant now) {
        this.status = AppointmentStatus.CANCELLED;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public Dealership getDealership() {
        return dealership;
    }

    public Customer getCustomer() {
        return customer;
    }

    public Vehicle getVehicle() {
        return vehicle;
    }

    public ServiceType getServiceType() {
        return serviceType;
    }

    public ServiceBay getServiceBay() {
        return serviceBay;
    }

    public Technician getTechnician() {
        return technician;
    }

    public Instant getStartTime() {
        return startTime;
    }

    public Instant getEndTime() {
        return endTime;
    }

    public AppointmentStatus getStatus() {
        return status;
    }

    public @Nullable String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
