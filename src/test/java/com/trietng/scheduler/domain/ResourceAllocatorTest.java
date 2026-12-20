package com.trietng.scheduler.domain;

import com.trietng.scheduler.domain.exception.ResourceConflictException;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResourceAllocatorTest {

    private final ResourceAllocator allocator = new ResourceAllocator();

    private final Dealership dealership = new Dealership(
            1L, "LON-WEST", "London West", "Europe/London", LocalTime.of(8, 0), LocalTime.of(18, 0));

    private final ServiceType oilChange = new ServiceType(
            1L, "OIL_CHANGE", "Oil Change", 60, QualificationCode.GENERAL_MECHANIC, BayType.STANDARD);

    private final ServiceType evBatteryCheck = new ServiceType(
            2L, "EV_BATTERY_CHECK", "EV Battery Check", 90, QualificationCode.EV_HIGH_VOLTAGE, BayType.EV_EQUIPPED);

    private final ServiceType motTest = new ServiceType(
            3L, "MOT_TEST", "MOT Test", 60, QualificationCode.MOT_TESTER, BayType.MOT_LANE);

    private ServiceBay bay(long id, BayType type, boolean active) {
        return new ServiceBay(id, dealership, "B-" + id, type, active);
    }

    private Technician tech(long id, boolean active, QualificationCode... qualifications) {
        return new Technician(id, dealership, "EMP-" + id, "Tech " + id, active, Set.of(qualifications));
    }

    @Test
    void allocatesExactStandardBayAndLeastSkilledQualifiedTechnician() {
        ServiceBay evBay = bay(1L, BayType.EV_EQUIPPED, true);
        ServiceBay heavyBay = bay(2L, BayType.HEAVY_DUTY, true);
        ServiceBay stdBay = bay(3L, BayType.STANDARD, true);

        Technician evMaster = tech(1L, true,
                QualificationCode.GENERAL_MECHANIC,
                QualificationCode.BRAKE_SPECIALIST,
                QualificationCode.EV_HIGH_VOLTAGE);
        Technician brakeGeneralist = tech(2L, true,
                QualificationCode.GENERAL_MECHANIC,
                QualificationCode.BRAKE_SPECIALIST);
        Technician generalist = tech(3L, true, QualificationCode.GENERAL_MECHANIC);

        ResourceAllocator.Allocation allocation = allocator.allocate(
                oilChange,
                List.of(evBay, heavyBay, stdBay),
                Set.of(),
                List.of(evMaster, brakeGeneralist, generalist),
                Set.of());

        assertThat(allocation.bay()).isSameAs(stdBay);
        assertThat(allocation.technician()).isSameAs(generalist);
    }

    @Test
    void standardJobFallsBackToHeavyDutyThenEvEquippedWhenEarlierBaysAreBusy() {
        ServiceBay stdBay = bay(1L, BayType.STANDARD, true);
        ServiceBay heavyBay = bay(2L, BayType.HEAVY_DUTY, true);
        ServiceBay evBay = bay(3L, BayType.EV_EQUIPPED, true);
        ServiceBay motBay = bay(4L, BayType.MOT_LANE, true);
        Technician generalist = tech(1L, true, QualificationCode.GENERAL_MECHANIC);

        ResourceAllocator.Allocation firstFallback = allocator.allocate(
                oilChange,
                List.of(motBay, evBay, heavyBay, stdBay),
                Set.of(1L),
                List.of(generalist),
                Set.of());
        assertThat(firstFallback.bay()).isSameAs(heavyBay);

        ResourceAllocator.Allocation secondFallback = allocator.allocate(
                oilChange,
                List.of(motBay, evBay, heavyBay, stdBay),
                Set.of(1L, 2L),
                List.of(generalist),
                Set.of());
        assertThat(secondFallback.bay()).isSameAs(evBay);
    }

    @Test
    void standardJobNeverUsesMotLane() {
        ServiceBay motBay = bay(1L, BayType.MOT_LANE, true);
        Technician generalist = tech(1L, true, QualificationCode.GENERAL_MECHANIC);

        assertThatThrownBy(() -> allocator.allocate(
                oilChange,
                List.of(motBay),
                Set.of(),
                List.of(generalist),
                Set.of()))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ResourceConflictException) ex).errorCode())
                        .isEqualTo("NO_COMPATIBLE_BAY_AVAILABLE"));
    }

    @Test
    void tieBreaksByLowestIdForEqualBayRankAndEqualSkillCount() {
        ServiceBay stdBayHigh = bay(20L, BayType.STANDARD, true);
        ServiceBay stdBayLow = bay(10L, BayType.STANDARD, true);
        Technician techHigh = tech(9L, true, QualificationCode.GENERAL_MECHANIC, QualificationCode.BRAKE_SPECIALIST);
        Technician techLow = tech(4L, true, QualificationCode.GENERAL_MECHANIC, QualificationCode.MOT_TESTER);

        ResourceAllocator.Allocation allocation = allocator.allocate(
                oilChange,
                List.of(stdBayHigh, stdBayLow),
                Set.of(),
                List.of(techHigh, techLow),
                Set.of());

        assertThat(allocation.bay()).isSameAs(stdBayLow);
        assertThat(allocation.technician()).isSameAs(techLow);
    }

    @Test
    void ignoresInactiveResourcesForBothBaysAndTechnicians() {
        ServiceBay inactiveStd = bay(1L, BayType.STANDARD, false);
        ServiceBay activeHeavy = bay(2L, BayType.HEAVY_DUTY, true);
        Technician inactiveGeneralist = tech(1L, false, QualificationCode.GENERAL_MECHANIC);
        Technician activeSpecialist = tech(2L, true,
                QualificationCode.GENERAL_MECHANIC, QualificationCode.EV_HIGH_VOLTAGE);

        ResourceAllocator.Allocation allocation = allocator.allocate(
                oilChange,
                List.of(inactiveStd, activeHeavy),
                Set.of(),
                List.of(inactiveGeneralist, activeSpecialist),
                Set.of());

        assertThat(allocation.bay()).isSameAs(activeHeavy);
        assertThat(allocation.technician()).isSameAs(activeSpecialist);
    }

    @Test
    void throwsNoCompatibleBayAvailableWhenAllCompatibleBaysAreBusy() {
        ServiceBay evBay = bay(1L, BayType.EV_EQUIPPED, true);
        ServiceBay stdBay = bay(2L, BayType.STANDARD, true);
        Technician evTech = tech(1L, true, QualificationCode.EV_HIGH_VOLTAGE);

        assertThatThrownBy(() -> allocator.allocate(
                evBatteryCheck,
                List.of(evBay, stdBay),
                Set.of(1L),
                List.of(evTech),
                Set.of()))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ResourceConflictException) ex).errorCode())
                        .isEqualTo("NO_COMPATIBLE_BAY_AVAILABLE"));
    }

    @Test
    void throwsNoQualifiedTechnicianAvailableWhenNoFreeQualifiedTechExists() {
        ServiceBay motBay = bay(1L, BayType.MOT_LANE, true);
        Technician busyMotTech = tech(1L, true, QualificationCode.MOT_TESTER);
        Technician freeGeneralist = tech(2L, true, QualificationCode.GENERAL_MECHANIC);
        Technician inactiveMotTech = tech(3L, false, QualificationCode.MOT_TESTER);

        assertThatThrownBy(() -> allocator.allocate(
                motTest,
                List.of(motBay),
                Set.of(),
                List.of(busyMotTech, freeGeneralist, inactiveMotTech),
                Set.of(1L)))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ResourceConflictException) ex).errorCode())
                        .isEqualTo("NO_QUALIFIED_TECHNICIAN_AVAILABLE"));
    }
}
