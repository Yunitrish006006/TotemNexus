## ADDED Requirements

### Requirement: Explicit automatic route selection uses the bound source

The Nexus map SHALL provide an Auto Route action whose source is the currently bound and server-validated Nexus interface and whose target is the most recently clicked valid map destination. Selecting a map node SHALL NOT authorize that node as a route source. The action SHALL submit only the bound source identity and target identity to the existing server-authoritative planner.

The server SHALL decide whether the route remains direct or uses authorized relay arrays and SHALL select the optimal legal route under the existing deterministic planning rules. The client SHALL NOT submit relay choices, costs, durations, or route geometry.

#### Scenario: Latest click becomes the target

- **GIVEN** the player has a valid bound Nexus source
- **WHEN** the player left-clicks a valid destination and activates Auto Route
- **THEN** the route request uses the bound source and that most recently clicked destination
- **AND** the server selects direct or relayed travel without accepting client-authored relays

#### Scenario: A later click replaces the target

- **WHEN** the player clicks a second valid destination before activating Auto Route
- **THEN** the second destination replaces the first as the route target
- **AND** no remote node becomes an executable route source

#### Scenario: Auto Route is not actionable

- **WHEN** there is no valid clicked target, the target equals the bound source, a request is pending, or the screen is read-only
- **THEN** Auto Route cannot send a route request

### Requirement: Selected route is visualized on the map

After a successful server route response, the Nexus map SHALL derive an ordered display path from the bound source, the authorized relay sequence returned by the server, and the selected target. It SHALL draw the projectable same-dimension portions as clipped line segments using the existing map pan and zoom transform. Route lines SHALL render below destination markers and SHALL update or clear when the target, quote, dimension, page, pan, or zoom state changes.

The client SHALL NOT infer hidden relay identities or locations. When an authorized route node is unavailable from the visible map data, or an edge crosses dimensions, the map SHALL present the path as partial or discontinuous without fabricating a straight geographic segment.

#### Scenario: Direct route is drawn

- **WHEN** the server selects a direct route whose source and target are projectable in the active dimension
- **THEN** the map draws one clipped segment connecting their projected positions

#### Scenario: Relayed route is drawn in server order

- **WHEN** the server returns one or more authorized relay identifiers that are projectable
- **THEN** the map connects source, relays, and target in the exact server-returned order
- **AND** the client does not reorder or optimize the path

#### Scenario: Cross-dimension edge is not fabricated

- **WHEN** consecutive route nodes occupy different dimensions
- **THEN** the map does not draw a straight geographic segment between them
- **AND** it presents a localized discontinuity indication while retaining the textual route summary

#### Scenario: Observer remains read-only

- **WHEN** an authorized observer reconstructs the Nexus map route
- **THEN** the same semantic route can be rendered without framebuffer data
- **AND** interacting with Auto Route or the path sends no mutation, lifecycle, route, or teleport packet
