package com.trietng.scheduler.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "service_types")
public class ServiceType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "required_qualification", nullable = false, length = 32)
    private QualificationCode requiredQualification;

    @Enumerated(EnumType.STRING)
    @Column(name = "required_bay_type", nullable = false, length = 32)
    private BayType requiredBayType;

    protected ServiceType() {
    }

    public ServiceType(
            Long id,
            String code,
            String name,
            int durationMinutes,
            QualificationCode requiredQualification,
            BayType requiredBayType) {
        this.id = id;
        this.code = code;
        this.name = name;
        this.durationMinutes = durationMinutes;
        this.requiredQualification = requiredQualification;
        this.requiredBayType = requiredBayType;
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public int getDurationMinutes() {
        return durationMinutes;
    }

    public QualificationCode getRequiredQualification() {
        return requiredQualification;
    }

    public BayType getRequiredBayType() {
        return requiredBayType;
    }
}
