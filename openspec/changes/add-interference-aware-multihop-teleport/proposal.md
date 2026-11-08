# Change: Add interference-aware multi-hop teleport

## Why

Teleport arrays currently quote routes independently. Dense networks therefore have no spatial interaction, and adding an intermediate array cannot improve travel time. We want nearby arrays along a route to create bounded soft interference while allowing the server to select a faster legal multi-hop route. Direct teleport must always remain available when otherwise legal; relays are an optimization, not a requirement.

## What Changes

- Add bounded same-dimension corridor interference by accumulating every saved structural block of active teleport arrays near a route, with per-array diminishing saturation.
- Add deterministic server-side route planning with at most three intermediate arrays.
- Charge the fixed preparation term once per teleport session, while distance, stability and interference are calculated per leg.
- Keep direct travel as a candidate and automatically select the fastest legal route.
- Sum food and cross-dimension shard costs across all legs, reserve all used arrays atomically, and revalidate the exact route before execution.
- Show the selected route, direct-versus-routed time, interference, cost and risk in the Nexus teleport UI.
- Extend the module-owned semantic Observer payload without exposing unauthorized array identity or location.

## Impact

- Primary owner: `TotemNexus`.
- Contract consumers to inspect: `TotemCore`, `TotemObserver`, `TotemRemnant`, and `TotemDiscordBridge`.
- Teleport authority, route selection, price calculation, reservation and commit remain server-side.
- If the semantic payload changes, the live `nexus` Observer protocol advances from version 6 to version 7; incompatible providers fall back to unsupported metadata.
- No commit, push, publication, or implementation is authorized by this proposal.

## Approved Product Decisions

- Interference corridor radius: 128 blocks in three dimensions, measured from every actual structural block to the route segment.
- Persist a versioned compact 11×11×11 relative structure-geometry snapshot so planning never loads chunks.
- Per-array saturation baseline: 24 weighted structural units.
- Per-array maximum after saturation: 40 ticks while idle, 80 ticks while reserved or cooling down.
- Total interference cap per leg after resistance: 120 ticks.
- Route search: direct route plus up to three authorized active relay arrays.
- Optimization priority: shortest quoted time first; cost and risk are tie-breakers.
- Every array used by a successful route receives normal route load, cooldown and wear.
