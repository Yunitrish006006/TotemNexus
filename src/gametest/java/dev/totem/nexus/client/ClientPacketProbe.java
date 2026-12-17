package dev.totem.nexus.client;

/** Test-only counter for client packets. */
public final class ClientPacketProbe {
    private static dev.totem.nexus.network.RequestNexusTeleportRouteV2Payload routeRequest;
    private static dev.totem.nexus.network.NexusTeleportRouteV2Payload routeResponse;
    public static void resetRoute() { routeRequest = null; routeResponse = null; }
    public static void recordRouteRequest(dev.totem.nexus.network.RequestNexusTeleportRouteV2Payload p) { routeRequest = p; }
    public static void recordRouteResponse(dev.totem.nexus.network.NexusTeleportRouteV2Payload p) { routeResponse = p; }
    public static dev.totem.nexus.network.RequestNexusTeleportRouteV2Payload routeRequest() { return routeRequest; }
    public static dev.totem.nexus.network.NexusTeleportRouteV2Payload routeResponse() { return routeResponse; }
    private static dev.totem.nexus.network.AcceptNexusTeleportRoutePayload routeAcceptance;
    public static void recordRouteAcceptance(dev.totem.nexus.network.AcceptNexusTeleportRoutePayload p) { routeAcceptance = p; }
    public static dev.totem.nexus.network.AcceptNexusTeleportRoutePayload routeAcceptance() { return routeAcceptance; }
    private static dev.totem.nexus.network.RequestNexusRefreshV2Payload refreshRequest;
    private static dev.totem.nexus.network.NexusRefreshV2Payload refreshResponse;
    public static void recordRefreshRequest(dev.totem.nexus.network.RequestNexusRefreshV2Payload p) { refreshRequest = p; }
    public static void recordRefreshResponse(dev.totem.nexus.network.NexusRefreshV2Payload p) { refreshResponse = p; }
    public static dev.totem.nexus.network.RequestNexusRefreshV2Payload refreshRequest() { return refreshRequest; }
    public static dev.totem.nexus.network.NexusRefreshV2Payload refreshResponse() { return refreshResponse; }
    private static int mapUpdates;
    private static int refreshSends;
    public static void resetRefresh() { mapUpdates = 0; refreshSends = 0; refreshRequest = null; refreshResponse = null; }
    public static void recordMapUpdate() { mapUpdates++; }
    public static void recordRefresh() { refreshSends++; }
    public static int mapUpdates() { return mapUpdates; }
    public static int refreshSends() { return refreshSends; }
    private static int sends;
    private static int teleportSends;
    private static int pageSends;
    private ClientPacketProbe() { }
    public static void reset() { sends = 0; teleportSends = 0; pageSends = 0; routeAcceptance = null; }
    public static void record() { sends++; }
    public static void recordTeleport() { teleportSends++; }
    public static int teleportSends() { return teleportSends; }
    public static void recordPage() { pageSends++; }
    public static int pageSends() { return pageSends; }
    public static int sends() { return sends; }
}
