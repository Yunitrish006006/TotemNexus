## ADDED Requirements

### Requirement: Bounded server-authoritative route interference

The server SHALL persist a versioned compact geometry snapshot of every actual structural block found by the bounded teleport-array scan. For a same-dimension teleport edge, every saved structural block of each ACTIVE non-endpoint array within the configured three-dimensional corridor radius SHALL contribute its bounded material weight and distance falloff. The server SHALL combine those block contributions through a configured diminishing saturation function before applying endpoint resistance and a configured per-edge cap. Cross-dimension edges SHALL NOT use geometric corridor interference.

The server SHALL use saved geometry bounds and a dimension-scoped spatial index to reject distant structures before exact block evaluation. Planning and interference evaluation SHALL NOT load chunks. Structure geometry SHALL refresh with its owning structure snapshot.

Unauthorized arrays MAY contribute to the aggregate penalty, but the server SHALL NOT disclose their identity, name, position or individual contribution to the travelling player, client payload or Observer payload. Planning SHALL NOT load chunks to discover interferers.

#### Scenario: Every nearby structural block contributes

- **WHEN** structural blocks of an active non-endpoint array lie inside a same-dimension route corridor
- **THEN** the server accumulates every eligible block's bounded material weight and three-dimensional distance falloff
- **AND** converts the accumulated value through the per-array saturation formula
- **AND** clamps final edge interference after resistance to the configured cap

#### Scenario: Large structure approaches a finite maximum

- **WHEN** additional eligible blocks are added to an already interfering array
- **THEN** each additional block increases that array's contribution
- **AND** diminishing returns prevent the array from exceeding its state-specific maximum

#### Scenario: Geometry refresh survives reload

- **WHEN** an array structure is rescanned and the world is saved and reloaded
- **THEN** its compact relative geometry and bounded cell weights remain available for route planning
- **AND** planning does not load the array's chunks

#### Scenario: Private interferer remains anonymous

- **WHEN** an array that the player is not authorized to discover affects a quote
- **THEN** the player may receive only the aggregate interference value
- **AND** no payload reveals that array's identity, name, coordinates or individual contribution

#### Scenario: Cross-dimension edge has no geometric corridor

- **WHEN** an edge crosses dimensions
- **THEN** the server applies existing cross-dimension terms
- **AND** does not project a straight-line interference corridor between dimensions

### Requirement: Deterministic fastest legal multi-hop planning

The server SHALL compare the direct route with legal routes containing no more than three authorized ACTIVE relay arrays. Candidate discovery and graph exploration SHALL be bounded, SHALL use saved server state, SHALL reject repeated nodes, and SHALL NOT load chunks during planning.

The server SHALL select the route with the lowest quoted duration. Exact ties SHALL prefer direct travel, then fewer relays, fewer shards, lower food cost, lower risk, and stable node identifier ordering.

#### Scenario: Relay is selected when faster

- **GIVEN** both direct and relayed routes are legal
- **WHEN** interference makes the relayed route's complete quote shorter
- **THEN** the server selects the relayed route

#### Scenario: Direct travel remains available

- **GIVEN** a direct route is otherwise legal
- **WHEN** nearby arrays add interference
- **THEN** the direct route remains a candidate
- **AND** interference alone does not force relay use

#### Scenario: Equal duration prefers direct travel

- **WHEN** a direct and relayed route have equal complete duration
- **THEN** the server selects the direct route

### Requirement: One preparation session covers every route edge

A multi-hop route SHALL use one countdown session. The fixed preparation term and final target-type surcharge SHALL be charged once for the complete route. Distance or cross-dimension time, stability penalty and interference SHALL be accumulated per edge. Applicable phase-speed contributions SHALL be counted at most once per unique used array. The existing final clamp and interface specialization SHALL be applied once to the complete route quote.

#### Scenario: Relay does not repeat fixed preparation time

- **WHEN** the selected route contains one or more relays
- **THEN** the quote contains one fixed preparation term
- **AND** each edge contributes only its edge-specific duration terms

### Requirement: Route costs, risks and capacity are atomic

The server SHALL sum food and shard costs across all edges, preserve the minimum shard charge for every cross-dimension edge, and present the aggregate before acceptance. Every edge SHALL pass permission, material, capacity and safety validation. Every unique used array SHALL be reserved atomically and receive normal load, cooldown and wear only after a successful route.

Payment SHALL occur once after successful final landing. Failure, cancellation or invalidation SHALL release all route reservations and SHALL NOT partially charge the player.

#### Scenario: One route endpoint cannot be reserved

- **WHEN** any used source, relay or target array cannot be reserved
- **THEN** route start fails
- **AND** every reservation acquired for that attempt is released
- **AND** no payment is deducted

#### Scenario: Successful route accounts for every used array

- **WHEN** the player successfully completes a relayed route
- **THEN** the aggregate payment is committed once
- **AND** every unique used array receives its normal route load, cooldown and wear

### Requirement: Accepted route identity is revalidated

The server SHALL bind the accepted quote to an ordered route and server-generated fingerprint. The client SHALL NOT submit authoritative relay choices, costs or durations. The server SHALL revalidate route permissions, state, capacity, price inputs and fingerprint before countdown start and final commit.

If the accepted route changes, the server SHALL cancel the session and require a refreshed quote. It SHALL NOT silently reroute or reprice the accepted session. Any bounded endpoint tickets SHALL be released on success, cancellation, disconnect, timeout or failure.

#### Scenario: Route changes during countdown

- **WHEN** a relay becomes unavailable or the route fingerprint no longer matches
- **THEN** the server cancels the session
- **AND** releases every reservation and endpoint ticket
- **AND** requires the player to accept a refreshed quote

### Requirement: Route presentation preserves authority and privacy

The Nexus Screen SHALL present whether the selected route is direct or relayed, authorized relay identity, direct-versus-selected duration, aggregate interference, cost and risk. It SHALL submit only the requested target and server route fingerprint when accepting.

The module-owned Observer provider SHALL expose equivalent read-only semantics, redact unauthorized interferers, remain framebuffer-free and suppress all mutation and action packets. A changed semantic payload SHALL use a new exact protocol version; an absent or incompatible provider SHALL fall back to unsupported metadata without constructing a replacement Screen.

#### Scenario: Player reviews a faster relayed route

- **WHEN** the server selects a relay route
- **THEN** the Screen shows its authorized relay sequence and aggregate quote
- **AND** shows the direct duration for comparison

#### Scenario: Observer views the route quote

- **WHEN** an authorized observer views a target's Nexus route Screen
- **THEN** the provider reconstructs the read-only semantic state without framebuffer data
- **AND** viewer input cannot accept, alter or execute the target's route
