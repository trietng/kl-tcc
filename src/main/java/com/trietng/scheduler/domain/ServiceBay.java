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

@Entity
@Table(name = "service_bays")
public class ServiceBay {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dealership_id", nullable = false)
    private Dealership dealership;

    @Column(name = "bay_number", nullable = false, length = 32)
    private String bayNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "bay_type", nullable = false, length = 32)
    private BayType bayType;

    @Column(nullable = false)
    private boolean active;

    protected ServiceBay() {
    }

    public ServiceBay(Long id, Dealership dealership, String bayNumber, BayType bayType, boolean active) {
        this.id = id;
        this.dealership = dealership;
        this.bayNumber = bayNumber;
        this.bayType = bayType;
        this.active = active;
    }

    public Long getId() {
        return id;
    }

    public Dealership getDealership() {
        return dealership;
    }

    public String getBayNumber() {
        return bayNumber;
    }

    public BayType getBayType() {
        return bayType;
    }

    public boolean isActive() {
        return active;
    }
}
