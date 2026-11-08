## Context

Nexus already owns server-authoritative quotes, route stability, capacity reservations, countdown sessions, payment and final teleport commit. The new feature must compose those mechanisms without allowing the client to choose hidden nodes, forge a cheaper route, or infer private array locations.

The live module-owned Observer provider uses `nexus` protocol 6. Any semantic payload change therefore requires an exact protocol transition rather than relying on stale workspace metadata.

## Goals / Non-Goals

### Goals

- Make active arrays near a same-dimension route create bounded soft interference.
- Let a suitable authorized relay make a trip faster without making relays mandatory.
- Quote and execute one deterministic route under server authority.
- Preserve privacy, bounded planning work, atomic payment and array lifecycle accounting.

### Non-Goals

- Loading arbitrary chunks to discover possible relays or interferers.
- Revealing unauthorized array names, identifiers or coordinates.
- Giving the client authority over route selection, price or reservation.
- Supporting unbounded graph search or arbitrary player-authored routes in this change.

## Decisions

### 1. Bounded route graph

The privacy projection contains the source, requested target, and at most 128 ACTIVE lodestone arrays that the current player is authorized to use and that are already present in the server's saved registry/snapshot. Production planning deterministically shortlists at most 16 of those relays by distance to the direct source-target segment, with UUID ordering for equal distance. A route may contain at most three relays, may not repeat a node, and always competes with the direct edge.

Candidates are ordered deterministically. Equal results use stable UUID ordering after the route-level tie-breakers. Planning never loads chunks.

While the requesting player remains connected, every terminal planning failure, invalidated input, scheduler rejection or bounded-work contract violation completes the current request exactly once with an unavailable result so client and server pending state can clear. A superseded job is cancelled silently because its replacement owns the current reply and the stale callback must not mutate shared route-session state. Disconnect and server shutdown also remain silent cleanup paths because no live requester can receive the result.

### 2. Whole-structure corridor interference

The existing scan already identifies every structural position inside the bounded 11×11×11 envelope, but the persisted `SpaceStructureSnapshot` currently retains only aggregate material values. The change adds a versioned compact geometry snapshot containing relative occupied cells and a bounded weight derived from each cell's existing `structure_capacity`. This server-only geometry is refreshed whenever the structure snapshot is refreshed. It is never sent as private raw geometry to player or Observer payloads.

For same-dimension edges, every saved structural cell of every ACTIVE non-endpoint array is evaluated using its three-dimensional point-to-segment distance. A cell inside the 128-block corridor contributes its material weight multiplied by linear distance falloff. Cross-dimension edges do not use geometric corridor interference because there is no meaningful shared straight-line segment between dimensions.

```
cell_weight = clamp(structure_capacity, 1, 8)
cell_falloff = max(0, radius - distance) / radius
S = sum(cell_weight * cell_falloff)
maximum = idle ? 40 ticks : 80 ticks
array_penalty = maximum * S / (24 + S)
```

Thus every structural block contributes, while a large array approaches rather than exceeds its state-specific maximum. Reserved or cooling arrays use the higher maximum. Arithmetic uses fixed-point integers so results are deterministic. Per-array penalties are summed, reduced by the signed endpoint `interference_resistance` profile, and clamped to 0..120 ticks per edge.

The server first rejects arrays whose saved geometry bounds, expanded by the corridor radius, cannot intersect the route. A dimension-scoped fixed-bucket spatial index supplies nearby saved arrays for each same-dimension edge; only surviving arrays expand their compact cells for exact distance checks. Cross-dimension edges bypass the geometric index with no corridor interference. Planning and interference evaluation never load chunks.

Spatial lookup is part of the route work budget. Opening an edge query may calculate constant-size bounds and create iterators, but it must not scan buckets, inspect arrays, run exact geometry rejection or copy a complete candidate list. A resumable query cursor charges bucket traversal and array inspection before the existing per-cell cursor charges compact-cell evaluation. Reaching the exact 120-tick edge cap may finish the cursor early because all remaining structural contributions are non-negative.

Production planning admits the largest deterministic relay shortlist whose conservative cold-cache work bound fits the fair ten-minute interface budget. The direct edge is always admitted first. Relay candidates retain distance-to-direct-segment ordering and UUID tie-breaking, and every evaluated edge still includes every applicable interfering array. If even the direct edge cannot complete safely within the bound, the request returns unavailable instead of exceeding the server-tick budget.

Completed raw geometry influence may be reused through a server-memory-only bounded LRU edge cache. A cache entry is keyed by its directed endpoints, formula version and the current interference geometry epoch. It stores only server-private per-interferer raw geometric influence, never player-visible interferer identity. Busy/cooling state is applied to each raw contribution and endpoint resistance is applied to the aggregate after a hit, so those transient values do not require geometry recomputation.

Any node creation, deletion, movement, dimension change, structure rescan, structural material/weight change, activation change, persistence reload or migration increments the interference geometry epoch. Entries from an older epoch are misses and are removed by bounded LRU eviction; mutation paths do not synchronously walk the cache. A cold miss always uses the same budgeted cursor as an uncached calculation, and incomplete, cancelled or invalidated calculations are never published.

Unauthorized arrays may affect the aggregate server result, but their identity, name, coordinates and individual contribution never enter the player or Observer payload.

### 3. One preparation session, multiple edges

The route quote is decomposed as:

```
60 ticks once
+ final target-type surcharge once
+ sum(each edge's distance or cross-dimension term)
+ sum(each edge's stability penalty)
+ sum(each edge's interference)
- sum(each unique used array's applicable phase-speed contribution once)
```

Intermediate edges do not add another fixed 60 ticks, final-target surcharge, or per-edge 40-tick minimum. The existing final clamp and interface specialization are applied once to the complete route quote.

### 4. Fastest legal route selection

The server chooses the legal candidate with the lowest quoted ticks. Ties resolve in this order:

1. direct route;
2. fewer relays;
3. fewer amethyst shards;
4. lower food cost;
5. lower aggregate risk;
6. stable node UUID order.

This makes relay use optional: interference may make a relay faster, but never invalidates an otherwise legal direct route.

### 5. Aggregate cost, risk and lifecycle

Food and shard costs are calculated for each edge and summed. Every cross-dimension edge retains its minimum shard cost. Payment is deducted once, after successful final landing, using the existing server-authoritative transaction boundary.

Every edge must satisfy permission, capacity, material and safety rules. Route stability uses the weakest edge; deviation uses the worst eligible edge; damage probability is composed across edges and capped by the existing safety policy.

Every unique array in the chosen route is reserved atomically. Successful travel applies normal route load, cooldown, wear and audit effects to all used arrays. Failure releases every reservation and does not partially charge the player.

### 6. Route integrity and bounded loading

The countdown session stores the ordered node IDs plus a server-generated fingerprint over route identity, quote inputs and authorization state. The client submits only the target and fingerprint.

Before countdown start and before commit, the server recomputes legality and the fingerprint. Changed permissions, array state, cost, route, or capacity cancel the session and require a refreshed quote; the server never silently reroutes or reprices an accepted session.

Planning uses saved state only. After acceptance, the session may acquire bounded tickets for the final target and at most three relay endpoints, and must release them on success, cancellation, disconnect, timeout or failure.

### 7. UI, privacy and Observer

The semantic payload may contain authorized relay IDs/names, direct and selected times, anonymous aggregate interference, aggregate cost/risk and the route fingerprint. It must not contain private interferer identity or position.

The production Screen explains whether the route is direct or relayed and why the selected route is faster. The module-owned Observer provider reconstructs the same read-only semantics without framebuffer transfer and suppresses all mutation/input packets. If payload shape changes, protocol 6 advances to 7; missing or incompatible providers expose unsupported metadata only.

## Risks / Trade-offs

- Dense saved registries and per-cell geometry could make graph search expensive. Budgeted spatial lookup, expanded-bounds rejection, exact saturation, deterministic deadline admission, a bounded epoch-validated cache and worst-case performance tests keep cold and warm work bounded.
- Anonymous interference can change a quote without naming its cause. The UI reports only aggregate interference to preserve privacy.
- A time-first planner can select a more expensive route. Cost and risk remain visible and become tie-breakers; changing the primary objective requires a separate product decision.
- Multi-endpoint reservations increase contention. Atomic acquisition and full rollback avoid partial ownership.

## Validation Strategy

- Unit tests for geometry snapshot persistence, three-dimensional per-cell corridor geometry, saturation, caps, resistance, quote decomposition and deterministic tie-breaking.
- Server GameTests for permissions, private-node redaction, atomic reservations/payment, route invalidation, bounded tickets and lifecycle cleanup.
- Client GameTests at native scale for direct and relayed presentations.
- Observer provider compatibility, input suppression, privacy/redaction and close-cleanup tests.
- Dedicated three-JVM E2E and Production Runtime probe for target/viewer/server separation.
- Gradle build/test and impacted-consumer review across Core, Observer, Remnant and Discord Bridge.

## Approved Product Decisions

- The whole-structure formula uses an initial radius of 128, saturation baseline of 24 weighted structural units, idle maximum of 40 ticks, busy maximum of 80 ticks and per-edge cap of 120 ticks.
- Shortest complete quoted time is always the primary route objective, even when that route consumes more food or shards. Cost and risk remain visible and are used only by the defined tie-breakers.
- Every source, relay and target array actually used by a successful route receives its normal route load, cooldown and wear.
- No product questions remain open for implementation.
