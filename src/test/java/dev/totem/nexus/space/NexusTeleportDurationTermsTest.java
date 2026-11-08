package dev.totem.nexus.space;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NexusTeleportDurationTermsTest {
    @Test
    void sameDimensionLodestoneRetainsTheExistingDirectGoldenResult() {
        NexusTeleportDurationTerms terms = NexusTeleportDurationTerms.direct(
                false, SpaceUnitType.LODESTONE, true, 320, 0.75D, 12);

        assertEquals(60, terms.fixedPreparationTicks());
        assertEquals(0, terms.targetSurchargeTicks());
        assertEquals(10, terms.edgeTravelTicks());
        assertEquals(20, terms.stabilityPenaltyTicks());
        assertEquals(12, terms.phaseSpeedTicks());
        assertEquals(90, terms.unadjustedTicks());
        assertEquals(78, terms.totalTicks());
    }

    @Test
    void crossDimensionDeathTargetRetainsTheExistingDirectGoldenResult() {
        NexusTeleportDurationTerms terms = NexusTeleportDurationTerms.direct(
                false, SpaceUnitType.DEATH, false, -1, 0.5D, 15);

        assertEquals(60, terms.fixedPreparationTicks());
        assertEquals(40, terms.targetSurchargeTicks());
        assertEquals(100, terms.edgeTravelTicks());
        assertEquals(40, terms.stabilityPenaltyTicks());
        assertEquals(240, terms.unadjustedTicks());
        assertEquals(225, terms.totalTicks());
    }

    @Test
    void everyTargetVariantKeepsItsExistingSurcharge() {
        assertEquals(50, terms(SpaceUnitType.PLAYER).targetSurchargeTicks());
        assertEquals(40, terms(SpaceUnitType.DEATH).targetSurchargeTicks());
        assertEquals(20, terms(SpaceUnitType.TEMPORARY).targetSurchargeTicks());
        assertEquals(0, terms(SpaceUnitType.LODESTONE).targetSurchargeTicks());
        assertEquals(0, terms(SpaceUnitType.SYSTEM).targetSurchargeTicks());
    }

    @Test
    void sameAndCrossDimensionTargetVariantsMatchExistingGoldenTotals() {
        assertEquals(78, goldenTotal(SpaceUnitType.LODESTONE, true));
        assertEquals(118, goldenTotal(SpaceUnitType.DEATH, true));
        assertEquals(128, goldenTotal(SpaceUnitType.PLAYER, true));
        assertEquals(98, goldenTotal(SpaceUnitType.TEMPORARY, true));
        assertEquals(78, goldenTotal(SpaceUnitType.SYSTEM, true));

        assertEquals(168, goldenTotal(SpaceUnitType.LODESTONE, false));
        assertEquals(208, goldenTotal(SpaceUnitType.DEATH, false));
        assertEquals(218, goldenTotal(SpaceUnitType.PLAYER, false));
        assertEquals(188, goldenTotal(SpaceUnitType.TEMPORARY, false));
        assertEquals(168, goldenTotal(SpaceUnitType.SYSTEM, false));
    }

    @Test
    void clampingOrderMatchesTheExistingDirectCalculation() {
        NexusTeleportDurationTerms slow = NexusTeleportDurationTerms.direct(
                false, SpaceUnitType.PLAYER, false, -1, 0.0D, -20);
        NexusTeleportDurationTerms fast = NexusTeleportDurationTerms.direct(
                false, SpaceUnitType.LODESTONE, true, 0, 1.0D, 500);

        assertEquals(290, slow.unadjustedTicks());
        assertEquals(300, slow.totalTicks());
        assertEquals(60, fast.unadjustedTicks());
        assertEquals(40, fast.totalTicks());
    }

    @Test
    void sameUnitRetainsTheExistingZeroDurationSpecialCase() {
        NexusTeleportDurationTerms terms = NexusTeleportDurationTerms.direct(
                true, SpaceUnitType.LODESTONE, true, 0, 1.0D, 8);

        assertEquals(new NexusTeleportDurationTerms(0, 0, 0, 0, 0, 0, 0), terms);
    }

    private static NexusTeleportDurationTerms terms(SpaceUnitType targetType) {
        return NexusTeleportDurationTerms.direct(false, targetType, true, 0, 1.0D, 0);
    }

    private static int goldenTotal(SpaceUnitType targetType, boolean sameDimension) {
        return NexusTeleportDurationTerms.direct(
                false, targetType, sameDimension, sameDimension ? 320 : -1, 0.75D, 12).totalTicks();
    }
}
