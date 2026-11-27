## Why

The Nexus map already lets the server choose the fastest legal direct or multi-hop teleport route, but map clicks immediately request a quote and the chosen path is only described as text. Players need an explicit action that plans from the currently bound source to the most recently clicked map node, and they need to see that route spatially on the map.

## What Changes

- Add an Auto Route button to the map teleport view.
- Treat the most recently left-clicked valid destination as the button's target while keeping the currently bound Nexus interface as the only route source.
- Have the button request the existing server-authoritative planner, which decides whether relays are beneficial and selects the optimal legal route.
- Draw the returned source, authorized relay, and target sequence as clipped line segments over the map.
- Keep cross-dimension and unavailable route presentation explicit without inventing coordinates or exposing private relay data.
- Preserve the module-owned, read-only Observer screen and all input/packet suppression rules.

## Impact

- Affected specs: `teleport-routing`, `nexus-map-ui`.
- Affected code: Nexus map screen interaction/rendering, localized text, client visual tests, and Observer provider compatibility tests.
- The existing route request and server planner remain authoritative; this change does not authorize remote source nodes or client-selected relays.
- No shared TotemCore contract change is expected. The existing route summary already carries authorized relay identifiers, so the Observer protocol need not change unless implementation discovers missing semantics.
- No commit, push, publication, or implementation is authorized by this proposal.
