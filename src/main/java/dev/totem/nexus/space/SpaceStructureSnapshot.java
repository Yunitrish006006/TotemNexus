package dev.totem.nexus.space;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToIntFunction;

/** Persisted structural and material quote data embedded in {@code deadrecall:space_units}. */
public record SpaceStructureSnapshot(
        double completeness,
        double symmetry,
        double resonance,
        double interference,
        double environmentStability,
        double wear,
        int tier,
        int amethystCatalystBlocks,
        MaterialState material,
        GeometryState geometry) {
    public SpaceStructureSnapshot(
            double completeness,
            double symmetry,
            double resonance,
            double interference,
            double environmentStability,
            double wear,
            int tier) {
        this(completeness, symmetry, resonance, interference, environmentStability, wear, tier, 0,
                MaterialState.EMPTY, GeometryState.EMPTY);
    }

    public SpaceStructureSnapshot(
            double completeness,
            double symmetry,
            double resonance,
            double interference,
            double environmentStability,
            double wear,
            int tier,
            int amethystCatalystBlocks) {
        this(completeness, symmetry, resonance, interference, environmentStability, wear, tier, amethystCatalystBlocks,
                MaterialState.EMPTY, GeometryState.EMPTY);
    }

    public SpaceStructureSnapshot(
            double completeness,
            double symmetry,
            double resonance,
            double interference,
            double environmentStability,
            double wear,
            int tier,
            int amethystCatalystBlocks,
            MaterialState material) {
        this(completeness, symmetry, resonance, interference, environmentStability, wear, tier,
                amethystCatalystBlocks, material, GeometryState.EMPTY);
    }

    public SpaceStructureSnapshot {
        material = material == null ? MaterialState.EMPTY : material;
        geometry = geometry == null ? GeometryState.EMPTY : geometry;
    }

    public static final SpaceStructureSnapshot EMPTY = new SpaceStructureSnapshot(0, 0, 0, 0, 0, 0, 0, 0);
    public static final Codec<SpaceStructureSnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.DOUBLE.optionalFieldOf("completeness", 0D).forGetter(SpaceStructureSnapshot::completeness),
            Codec.DOUBLE.optionalFieldOf("symmetry", 0D).forGetter(SpaceStructureSnapshot::symmetry),
            Codec.DOUBLE.optionalFieldOf("resonance", 0D).forGetter(SpaceStructureSnapshot::resonance),
            Codec.DOUBLE.optionalFieldOf("interference", 0D).forGetter(SpaceStructureSnapshot::interference),
            Codec.DOUBLE.optionalFieldOf("environment_stability", 0D).forGetter(SpaceStructureSnapshot::environmentStability),
            Codec.DOUBLE.optionalFieldOf("wear", 0D).forGetter(SpaceStructureSnapshot::wear),
            Codec.INT.optionalFieldOf("tier", 0).forGetter(SpaceStructureSnapshot::tier),
            Codec.INT.optionalFieldOf("amethyst_catalyst_blocks", 0).forGetter(SpaceStructureSnapshot::amethystCatalystBlocks),
            MaterialState.CODEC.optionalFieldOf("material", MaterialState.EMPTY).forGetter(SpaceStructureSnapshot::material),
            GeometryState.CODEC.optionalFieldOf("geometry", GeometryState.EMPTY).forGetter(SpaceStructureSnapshot::geometry)
    ).apply(instance, SpaceStructureSnapshot::new));

    public int rawStructuralBlocks() { return material.value("raw_structural_blocks"); }
    public int effectiveStructureCapacity() { return material.value("effective_structure_capacity"); }
    public int maximumReachedDistance() { return material.value("maximum_reached_distance"); }
    public int materialProfileRevision() { return material.value("profile_revision"); }
    public boolean teleportArrayExpansionModeKnown() { return material.hasValue("expansion_mode"); }
    public int teleportArrayExpansionModeCode() { return material.value("expansion_mode"); }
    public int materialStability() { return material.value("stability"); }
    public int arrivalAccuracy() { return material.value("arrival_accuracy"); }
    public int targetLock() { return material.value("target_lock"); }
    public int arrivalSafety() { return material.value("arrival_safety"); }
    public int wearResistance() { return material.value("wear_resistance"); }
    public int maintenanceEfficiency() { return material.value("maintenance_efficiency"); }
    public int interferenceResistance() { return material.value("interference_resistance"); }
    public int foodEfficiency() { return material.value("food_efficiency"); }
    public int phaseSpeed() { return material.value("phase_speed"); }
    public int cooldownRecovery() { return material.value("cooldown_recovery"); }
    public int routeLoadCapacity() { return material.value("route_load_capacity"); }
    public int crossDimensionCatalystUnits() { return material.value("cross_dimension_catalyst_units"); }
    public Map<String, Integer> materialFamilyCounts() { return material.familyCounts(); }
    /** Signed scalar totals contributed by each material family. */
    public Map<String, Map<String, Integer>> materialFamilyContributions() {
        return material.familyContributions();
    }
    public Map<String, Integer> dimensionAffinity() { return material.dimensionAffinity(); }
    /** Legacy material data must be recalculated before it can affect a quote. */
    public boolean materialSnapshotStale() { return material.stale(); }
    /** Legacy snapshots without relative structural cells must be rescanned before route geometry is used. */
    public boolean geometrySnapshotStale() { return geometry.stale(); }
    /** Counts the profile blocks that actually emitted a local scan expansion. */
    public Map<String, Integer> localExpansionPathCounts() { return material.localExpansionPathCounts(); }

    public TeleportArrayMaterialAttributes materialAttributes() {
        return new TeleportArrayMaterialAttributes(
                effectiveStructureCapacity(), 0, materialStability(), arrivalAccuracy(), targetLock(), arrivalSafety(),
                wearResistance(), maintenanceEfficiency(), interferenceResistance(), foodEfficiency(), phaseSpeed(),
                cooldownRecovery(), routeLoadCapacity(), crossDimensionCatalystUnits(), dimensionAffinity()
        );
    }

    /** Compact server-only geometry inside the scan's fixed 11×11×11 envelope. */
    public record GeometryState(int schemaVersion, List<Integer> packedCells) {
        public static final int CURRENT_SCHEMA_VERSION = 1;
        public static final int RADIUS = TeleportArrayMaterialScan.MAX_DISTANCE;
        public static final int DIAMETER = RADIUS * 2 + 1;
        public static final int MAX_CELLS = DIAMETER * DIAMETER * DIAMETER - 1;
        public static final int MIN_WEIGHT = 1;
        public static final int MAX_WEIGHT = TeleportArrayMaterialAttributes.PROFILE_VALUE_LIMIT;
        private static final int COORDINATE_MASK = 0xF;
        private static final int POSITION_MASK = 0xFFF;
        private static final int PACKED_MASK = 0xFFFF;

        public static final GeometryState EMPTY = new GeometryState(0, List.of());
        public static final Codec<GeometryState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.optionalFieldOf("schema_version", 0).forGetter(GeometryState::schemaVersion),
                Codec.INT.listOf().optionalFieldOf("cells", List.of()).forGetter(GeometryState::packedCells)
        ).apply(instance, GeometryState::new));

        public GeometryState {
            schemaVersion = Math.max(0, schemaVersion);
            List<Integer> copied = List.copyOf(packedCells == null ? List.of() : packedCells);
            if (copied.size() > MAX_CELLS) {
                throw new IllegalArgumentException("Structure geometry exceeds the bounded scan envelope");
            }
            Set<Integer> positions = new HashSet<>();
            for (int packed : copied) {
                validatePackedCell(packed);
                if (!positions.add(packed & POSITION_MASK)) {
                    throw new IllegalArgumentException("Structure geometry contains a duplicate relative position");
                }
            }
            List<Integer> sorted = new ArrayList<>(copied);
            sorted.sort(Comparator.comparingInt(value -> value & POSITION_MASK));
            packedCells = List.copyOf(sorted);
        }

        public static GeometryState capture(
                BlockPos origin,
                Collection<BlockPos> positions,
                ToIntFunction<BlockPos> weightFor) {
            Objects.requireNonNull(origin, "Structure geometry origin cannot be null");
            Objects.requireNonNull(positions, "Structure geometry positions cannot be null");
            Objects.requireNonNull(weightFor, "Structure geometry weight resolver cannot be null");
            List<Integer> cells = new ArrayList<>(positions.size());
            for (BlockPos position : positions) {
                Objects.requireNonNull(position, "Structure geometry position cannot be null");
                cells.add(pack(
                        position.getX() - origin.getX(),
                        position.getY() - origin.getY(),
                        position.getZ() - origin.getZ(),
                        weightFor.applyAsInt(position)));
            }
            return new GeometryState(CURRENT_SCHEMA_VERSION, cells);
        }

        public boolean stale() {
            return schemaVersion != CURRENT_SCHEMA_VERSION;
        }

        public List<Cell> cells() {
            return packedCells.stream().map(GeometryState::unpack).toList();
        }

        public static int pack(int dx, int dy, int dz, int weight) {
            validateOffset(dx, "x");
            validateOffset(dy, "y");
            validateOffset(dz, "z");
            if (dx == 0 && dy == 0 && dz == 0) {
                throw new IllegalArgumentException("The lodestone origin is not a scanned structural cell");
            }
            int boundedWeight = TeleportArrayMaterialAttributes.clamp(weight, MIN_WEIGHT, MAX_WEIGHT);
            return (dx + RADIUS)
                    | ((dy + RADIUS) << 4)
                    | ((dz + RADIUS) << 8)
                    | (boundedWeight << 12);
        }

        public static Cell unpack(int packed) {
            validatePackedCell(packed);
            return new Cell(
                    (packed & COORDINATE_MASK) - RADIUS,
                    ((packed >> 4) & COORDINATE_MASK) - RADIUS,
                    ((packed >> 8) & COORDINATE_MASK) - RADIUS,
                    (packed >> 12) & COORDINATE_MASK);
        }

        private static void validatePackedCell(int packed) {
            if ((packed & ~PACKED_MASK) != 0) {
                throw new IllegalArgumentException("Structure geometry cell contains unsupported packed bits");
            }
            int encodedX = packed & COORDINATE_MASK;
            int encodedY = (packed >> 4) & COORDINATE_MASK;
            int encodedZ = (packed >> 8) & COORDINATE_MASK;
            int weight = (packed >> 12) & COORDINATE_MASK;
            if (encodedX >= DIAMETER || encodedY >= DIAMETER || encodedZ >= DIAMETER
                    || weight < MIN_WEIGHT || weight > MAX_WEIGHT) {
                throw new IllegalArgumentException("Structure geometry cell is outside its bounded encoding");
            }
            if (encodedX == RADIUS && encodedY == RADIUS && encodedZ == RADIUS) {
                throw new IllegalArgumentException("Structure geometry cannot contain the lodestone origin");
            }
        }

        private static void validateOffset(int offset, String axis) {
            if (offset < -RADIUS || offset > RADIUS) {
                throw new IllegalArgumentException("Structure geometry " + axis + " offset is outside the scan envelope");
            }
        }

        public record Cell(int dx, int dy, int dz, int weight) {
        }
    }

    public record MaterialState(
            int schemaVersion,
            Map<String, Integer> totals,
            Map<String, Integer> familyCounts,
            Map<String, Map<String, Integer>> familyContributions,
            Map<String, Integer> dimensionAffinity,
            Map<String, Integer> localExpansionPathCounts,
            boolean stale) {
        public static final int CURRENT_SCHEMA_VERSION = 1;
        /** The absence of material data in an old SavedData entry is deliberately stale. */
        public static final MaterialState EMPTY = new MaterialState(0, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), true);
        public static final Codec<MaterialState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.optionalFieldOf("schema_version", 0).forGetter(MaterialState::schemaVersion),
                Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("totals", Map.of()).forGetter(MaterialState::totals),
                Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("family_counts", Map.of()).forGetter(MaterialState::familyCounts),
                Codec.unboundedMap(Codec.STRING, Codec.unboundedMap(Codec.STRING, Codec.INT)).optionalFieldOf(
                        "family_contributions", Map.of()).forGetter(MaterialState::familyContributions),
                Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("dimension_affinity", Map.of()).forGetter(MaterialState::dimensionAffinity),
                Codec.unboundedMap(Codec.STRING, Codec.INT).optionalFieldOf("local_expansion_paths", Map.of())
                        .forGetter(MaterialState::localExpansionPathCounts),
                Codec.BOOL.optionalFieldOf("stale", true).forGetter(MaterialState::stale)
        ).apply(instance, MaterialState::new));

        /** Compatibility surface retained for callers that only have the original material maps. */
        public MaterialState(
                Map<String, Integer> totals,
                Map<String, Integer> familyCounts,
                Map<String, Integer> dimensionAffinity) {
            this(0, totals, familyCounts, Map.of(), dimensionAffinity, Map.of(), true);
        }

        public MaterialState {
            schemaVersion = Math.max(0, schemaVersion);
            totals = Map.copyOf(totals == null ? Map.of() : totals);
            familyCounts = Map.copyOf(familyCounts == null ? Map.of() : familyCounts);
            familyContributions = copyNestedMap(familyContributions);
            dimensionAffinity = Map.copyOf(dimensionAffinity == null ? Map.of() : dimensionAffinity);
            localExpansionPathCounts = Map.copyOf(localExpansionPathCounts == null ? Map.of() : localExpansionPathCounts);
            stale = stale || schemaVersion < CURRENT_SCHEMA_VERSION;
        }

        public int value(String key) {
            return totals.getOrDefault(key, 0);
        }

        public boolean hasValue(String key) {
            return totals.containsKey(key);
        }

        private static Map<String, Map<String, Integer>> copyNestedMap(Map<String, Map<String, Integer>> values) {
            if (values == null || values.isEmpty()) {
                return Map.of();
            }
            Map<String, Map<String, Integer>> copied = new java.util.LinkedHashMap<>();
            values.forEach((family, attributes) -> copied.put(family,
                    Map.copyOf(attributes == null ? Map.of() : attributes)));
            return Map.copyOf(copied);
        }
    }
}
