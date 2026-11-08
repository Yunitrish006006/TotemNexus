package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable ordered route identity shared by direct and future relayed quotes. */
public record NexusTeleportRoute(List<Node> nodes, List<Edge> edges) {
    public static final int MAX_RELAYS = 3;
    public static final int MIN_NODES = 2;
    public static final int MAX_NODES = MAX_RELAYS + MIN_NODES;

    public NexusTeleportRoute {
        nodes = List.copyOf(Objects.requireNonNull(nodes, "Route nodes cannot be null"));
        edges = List.copyOf(Objects.requireNonNull(edges, "Route edges cannot be null"));
        if (nodes.size() < MIN_NODES || nodes.size() > MAX_NODES) {
            throw new IllegalArgumentException(
                    "A teleport route requires 2 to " + MAX_NODES + " ordered nodes");
        }
        if (edges.size() != nodes.size() - 1) {
            throw new IllegalArgumentException("Route edges must connect every adjacent node exactly once");
        }
        for (int index = 0; index < edges.size(); index++) {
            Edge edge = edges.get(index);
            if (!edge.source().equals(nodes.get(index)) || !edge.target().equals(nodes.get(index + 1))) {
                throw new IllegalArgumentException("Route edge " + index + " does not match its ordered nodes");
            }
        }
    }

    public static NexusTeleportRoute direct(Node source, Node target) {
        return fromNodes(List.of(source, target));
    }

    public static NexusTeleportRoute fromNodes(List<Node> nodes) {
        Objects.requireNonNull(nodes, "Route nodes cannot be null");
        List<Edge> edges = new ArrayList<>(Math.max(0, nodes.size() - 1));
        for (int index = 0; index + 1 < nodes.size(); index++) {
            edges.add(new Edge(nodes.get(index), nodes.get(index + 1)));
        }
        return new NexusTeleportRoute(nodes, edges);
    }

    public int relayCount() {
        return nodes.size() - MIN_NODES;
    }

    /** Stable server-owned node identity; display and material data remain outside route identity. */
    public record Node(
            UUID id,
            SpaceUnitType type,
            ResourceKey<Level> dimension,
            BlockPos pos) {
        public Node {
            Objects.requireNonNull(id, "Route node ID cannot be null");
            Objects.requireNonNull(type, "Route node type cannot be null");
            Objects.requireNonNull(dimension, "Route node dimension cannot be null");
            pos = Objects.requireNonNull(pos, "Route node position cannot be null").immutable();
        }
    }

    public record Edge(Node source, Node target) {
        public Edge {
            Objects.requireNonNull(source, "Route edge source cannot be null");
            Objects.requireNonNull(target, "Route edge target cannot be null");
        }
    }
}
