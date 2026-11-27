## ADDED Requirements

### Requirement: Auto Route communicates explicit planning state

The map UI SHALL distinguish a clicked target awaiting planning, a pending server request, an available selected route, and an unavailable or stale route. The Auto Route control and narration SHALL use localized text and remain usable at supported native UI scales without overlapping existing controls or route details.

#### Scenario: Click awaits explicit planning

- **WHEN** a player left-clicks a valid map destination with no matching route response
- **THEN** the destination is visibly selected
- **AND** the Auto Route action is enabled
- **AND** teleport acceptance remains disabled until a matching server route is available

#### Scenario: Pending request prevents duplicates

- **WHEN** an Auto Route request is awaiting its server response
- **THEN** the UI communicates the pending state
- **AND** repeated activation does not send duplicate requests

#### Scenario: Native-scale layout remains legible

- **WHEN** the map screen is rendered at each supported native UI scale
- **THEN** Auto Route, teleport controls, route text, and map path remain legible and non-overlapping
