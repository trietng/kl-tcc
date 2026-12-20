package com.trietng.scheduler.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "vehicles")
public class Vehicle {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    @Column(nullable = false, unique = true, length = 17)
    private String vin;

    @Column(nullable = false, length = 64)
    private String make;

    @Column(nullable = false, length = 64)
    private String model;

    @Column(name = "model_year", nullable = false)
    private int modelYear;

    protected Vehicle() {
    }

    public Vehicle(Customer customer, String vin, String make, String model, int modelYear) {
        this.customer = customer;
        this.vin = vin;
        this.make = make;
        this.model = model;
        this.modelYear = modelYear;
    }

    public Vehicle(Long id, Customer customer, String vin, String make, String model, int modelYear) {
        this.id = id;
        this.customer = customer;
        this.vin = vin;
        this.make = make;
        this.model = model;
        this.modelYear = modelYear;
    }

    public Long getId() {
        return id;
    }

    public Customer getCustomer() {
        return customer;
    }

    public String getVin() {
        return vin;
    }

    public String getMake() {
        return make;
    }

    public String getModel() {
        return model;
    }

    public int getModelYear() {
        return modelYear;
    }
}
