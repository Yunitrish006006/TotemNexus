package dev.totem.nexus.map;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Builds the privacy-bounded, projectable portions of a server-selected route. */
public final class NexusMapRoutePath {
    private NexusMapRoutePath() { }

    public static Resolution resolve(
            UUID sourceId,
            List<UUID> relayIds,
            UUID targetId,
            Function<UUID, RouteNode> nodeLookup) {
        Objects.requireNonNull(sourceId, "Route source ID cannot be null");
        Objects.requireNonNull(relayIds, "Route relay IDs cannot be null");
        Objects.requireNonNull(targetId, "Route target ID cannot be null");
        Objects.requireNonNull(nodeLookup, "Route node lookup cannot be null");

        List<UUID> orderedIds = new ArrayList<>(relayIds.size() + 2);
        orderedIds.add(sourceId);
        orderedIds.addAll(relayIds);
        orderedIds.add(targetId);

        List<Edge> edges = new ArrayList<>(orderedIds.size() - 1);
        int omittedEdges = 0;
        for (int index = 0; index + 1 < orderedIds.size(); index++) {
            RouteNode source = nodeLookup.apply(orderedIds.get(index));
            RouteNode target = nodeLookup.apply(orderedIds.get(index + 1));
            if (source == null || target == null || !source.dimension().equals(target.dimension())) {
                omittedEdges++;
                continue;
            }
            edges.add(new Edge(source.id(), target.id()));
        }
        return new Resolution(edges, omittedEdges, orderedIds.size() - 1);
    }

    public record RouteNode(UUID id, String dimension) {
        public RouteNode {
            Objects.requireNonNull(id, "Route node ID cannot be null");
            dimension = Objects.requireNonNull(dimension, "Route node dimension cannot be null");
        }
    }

    public record Edge(UUID sourceId, UUID targetId) {
        public Edge {
            Objects.requireNonNull(sourceId, "Route edge source cannot be null");
            Objects.requireNonNull(targetId, "Route edge target cannot be null");
        }
    }

    public record Resolution(List<Edge> edges, int omittedEdges, int totalEdges) {
        public Resolution {
            edges = List.copyOf(Objects.requireNonNull(edges, "Route edges cannot be null"));
            if (omittedEdges < 0 || totalEdges < 1 || edges.size() + omittedEdges != totalEdges) {
                throw new IllegalArgumentException("Inconsistent route path resolution");
            }
        }

        public boolean partial() {
            return omittedEdges > 0;
        }
    }
}
