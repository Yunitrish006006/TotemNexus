package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Pure saved-state geometry for same-dimension teleport interference corridors. */
final class NexusTeleportInterferenceGeometry {
    static final int CORRIDOR_RADIUS = 128;
    static final int FALLOFF_SCALE = 1024;
    private static final double CORRIDOR_RADIUS_SQUARED = (double) CORRIDOR_RADIUS * CORRIDOR_RADIUS;

    private NexusTeleportInterferenceGeometry() {
    }

    /** Constant-work broad phase using the validated scan envelope, without decoding cells. */
    static boolean mayContribute(NexusTeleportRoute.Edge edge, SavedStructure array) {
        if (!sameDimension(edge, array) || isEndpoint(edge, array)
                || array.geometry().stale() || array.geometry().packedCells().isEmpty()) {
            return false;
        }
        double extent = SpaceStructureSnapshot.GeometryState.RADIUS + CORRIDOR_RADIUS;
        BlockPos origin = array.pos();
        return segmentIntersectsBox(edge.source().pos(), edge.target().pos(),
                origin.getX() - extent, origin.getY() - extent, origin.getZ() - extent,
                origin.getX() + extent, origin.getY() + extent, origin.getZ() + extent);
    }

    /** Decodes and evaluates exactly one validated saved cell; does not inspect its neighbours. */
    static long weightedCellContribution(NexusTeleportRoute.Edge edge, SavedStructure array, int packedCell) {
        var cell = SpaceStructureSnapshot.GeometryState.unpack(packedCell);
        BlockPos position = array.pos().offset(cell.dx(), cell.dy(), cell.dz());
        return (long) cell.weight() * fixedPointFalloff(edge.source().pos(), edge.target().pos(), position);
    }

    static List<CellFalloff> cellFalloffs(
            NexusTeleportRoute.Edge edge,
            SavedStructure array) {
        if (!sameDimension(edge, array)
                || isEndpoint(edge, array)
                || array.geometry().stale()) {
            return List.of();
        }

        List<SpaceStructureSnapshot.GeometryState.Cell> cells = array.geometry().cells();
        if (cells.isEmpty() || !expandedBoundsMayIntersect(edge, array.pos(), cells)) {
            return List.of();
        }

        List<CellFalloff> falloffs = new ArrayList<>(cells.size());
        for (SpaceStructureSnapshot.GeometryState.Cell cell : cells) {
            BlockPos position = array.pos().offset(cell.dx(), cell.dy(), cell.dz());
            int falloff = fixedPointFalloff(edge.source().pos(), edge.target().pos(), position);
            if (falloff > 0) {
                falloffs.add(new CellFalloff(position, cell.weight(), falloff));
            }
        }
        return List.copyOf(falloffs);
    }

    private static boolean sameDimension(NexusTeleportRoute.Edge edge, SavedStructure array) {
        return edge.source().dimension().equals(edge.target().dimension())
                && edge.source().dimension().equals(array.dimension());
    }

    private static boolean isEndpoint(NexusTeleportRoute.Edge edge, SavedStructure array) {
        return array.id().equals(edge.source().id()) || array.id().equals(edge.target().id());
    }

    private static boolean expandedBoundsMayIntersect(
            NexusTeleportRoute.Edge edge,
            BlockPos origin,
            List<SpaceStructureSnapshot.GeometryState.Cell> cells) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (SpaceStructureSnapshot.GeometryState.Cell cell : cells) {
            minX = Math.min(minX, origin.getX() + cell.dx());
            minY = Math.min(minY, origin.getY() + cell.dy());
            minZ = Math.min(minZ, origin.getZ() + cell.dz());
            maxX = Math.max(maxX, origin.getX() + cell.dx());
            maxY = Math.max(maxY, origin.getY() + cell.dy());
            maxZ = Math.max(maxZ, origin.getZ() + cell.dz());
        }
        return segmentIntersectsBox(
                edge.source().pos(),
                edge.target().pos(),
                (double) minX - CORRIDOR_RADIUS,
                (double) minY - CORRIDOR_RADIUS,
                (double) minZ - CORRIDOR_RADIUS,
                (double) maxX + CORRIDOR_RADIUS,
                (double) maxY + CORRIDOR_RADIUS,
                (double) maxZ + CORRIDOR_RADIUS);
    }

    private static boolean segmentIntersectsBox(
            BlockPos source,
            BlockPos target,
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ) {
        double[] interval = {0.0D, 1.0D};
        return clipAxis(source.getX(), target.getX() - (double) source.getX(), minX, maxX, interval)
                && clipAxis(source.getY(), target.getY() - (double) source.getY(), minY, maxY, interval)
                && clipAxis(source.getZ(), target.getZ() - (double) source.getZ(), minZ, maxZ, interval);
    }

    private static boolean clipAxis(double source, double delta, double minimum, double maximum, double[] interval) {
        if (delta == 0.0D) {
            return source >= minimum && source <= maximum;
        }
        double first = (minimum - source) / delta;
        double second = (maximum - source) / delta;
        if (first > second) {
            double swap = first;
            first = second;
            second = swap;
        }
        interval[0] = Math.max(interval[0], first);
        interval[1] = Math.min(interval[1], second);
        return interval[0] <= interval[1];
    }

    private static int fixedPointFalloff(BlockPos source, BlockPos target, BlockPos cell) {
        double segmentX = target.getX() - (double) source.getX();
        double segmentY = target.getY() - (double) source.getY();
        double segmentZ = target.getZ() - (double) source.getZ();
        double cellX = cell.getX() - (double) source.getX();
        double cellY = cell.getY() - (double) source.getY();
        double cellZ = cell.getZ() - (double) source.getZ();
        double segmentLengthSquared = segmentX * segmentX + segmentY * segmentY + segmentZ * segmentZ;
        double projection = segmentLengthSquared == 0.0D
                ? 0.0D
                : (cellX * segmentX + cellY * segmentY + cellZ * segmentZ) / segmentLengthSquared;
        projection = Math.max(0.0D, Math.min(1.0D, projection));

        double offsetX = cellX - segmentX * projection;
        double offsetY = cellY - segmentY * projection;
        double offsetZ = cellZ - segmentZ * projection;
        double distanceSquared = offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ;
        if (distanceSquared >= CORRIDOR_RADIUS_SQUARED) {
            return 0;
        }
        double distance = StrictMath.sqrt(distanceSquared);
        double scaled = (CORRIDOR_RADIUS - distance) * FALLOFF_SCALE / CORRIDOR_RADIUS;
        return Math.max(1, Math.min(FALLOFF_SCALE, (int) StrictMath.ceil(scaled)));
    }

    record CellFalloff(BlockPos position, int weight, int falloff) {
        CellFalloff {
            position = position.immutable();
        }
    }

    record SavedStructure(
            UUID id,
            ResourceKey<Level> dimension,
            BlockPos pos,
            SpaceStructureSnapshot.GeometryState geometry) {
        SavedStructure {
            Objects.requireNonNull(id, "Structure ID cannot be null");
            Objects.requireNonNull(dimension, "Structure dimension cannot be null");
            pos = Objects.requireNonNull(pos, "Structure position cannot be null").immutable();
            Objects.requireNonNull(geometry, "Structure geometry cannot be null");
        }
    }
}
