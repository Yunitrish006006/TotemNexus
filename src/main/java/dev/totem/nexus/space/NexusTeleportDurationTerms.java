package dev.totem.nexus.space;

/** Immutable decomposition of the existing direct-teleport preparation duration. */
record NexusTeleportDurationTerms(
        int fixedPreparationTicks,
        int targetSurchargeTicks,
        int edgeTravelTicks,
        int stabilityPenaltyTicks,
        int phaseSpeedTicks,
        int unadjustedTicks,
        int totalTicks) {
    static final int FIXED_PREPARATION_TICKS = 60;
    static final int MINIMUM_TOTAL_TICKS = 40;
    static final int MAXIMUM_TOTAL_TICKS = 300;

    static NexusTeleportDurationTerms direct(
            boolean sameUnit,
            SpaceUnitType targetType,
            boolean sameDimension,
            int distanceBlocks,
            double routeStability,
            int phaseSpeedTicks) {
        if (sameUnit) {
            return new NexusTeleportDurationTerms(0, 0, 0, 0, 0, 0, 0);
        }
        int targetSurcharge = targetSurchargeTicks(targetType);
        int edgeTravel = sameDimension
                ? Math.min(120, Math.max(0, distanceBlocks / 32))
                : 100;
        int stabilityPenalty = (int) Math.round((1.0D - routeStability) * 80.0D);
        int unadjusted = clamp(
                FIXED_PREPARATION_TICKS + targetSurcharge + edgeTravel + stabilityPenalty,
                MINIMUM_TOTAL_TICKS,
                MAXIMUM_TOTAL_TICKS);
        int total = clamp(
                unadjusted - phaseSpeedTicks,
                MINIMUM_TOTAL_TICKS,
                MAXIMUM_TOTAL_TICKS);
        return new NexusTeleportDurationTerms(
                FIXED_PREPARATION_TICKS,
                targetSurcharge,
                edgeTravel,
                stabilityPenalty,
                phaseSpeedTicks,
                unadjusted,
                total);
    }

    static int targetSurchargeTicks(SpaceUnitType targetType) {
        return switch (targetType) {
            case DEATH -> 40;
            case PLAYER -> 50;
            case TEMPORARY -> 20;
            default -> 0;
        };
    }

    static int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
