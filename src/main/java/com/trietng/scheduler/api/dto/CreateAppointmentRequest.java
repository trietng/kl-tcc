package com.trietng.scheduler.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.Nullable;

import java.time.Instant;

public record CreateAppointmentRequest(
        @NotNull Long dealershipId,
        @NotNull Long serviceTypeId,
        @NotNull Instant startTime,
        @Nullable Long customerId,
        @Nullable Long vehicleId,
        @Valid @Nullable CustomerInput customer,
        @Valid @Nullable VehicleInput vehicle) {

    public record CustomerInput(
            @NotBlank String fullName,
            @NotBlank @Email String email,
            @Nullable String phone) {
    }

    public record VehicleInput(
            @NotBlank @Pattern(regexp = "^[A-HJ-NPR-Z0-9]{17}$", message = "VIN must be 17 alphanumeric characters (excluding I, O, Q)") String vin,
            @NotBlank String make,
            @NotBlank String model,
            @Min(1900) @Max(2100) int modelYear) {
    }
}
