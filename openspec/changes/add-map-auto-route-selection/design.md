## Context

The current map selection path requests a route immediately. Route planning is already bounded and server-authoritative: the server compares direct travel with legal relay routes and returns only authorized relay identities. The client has map coordinates for visible entries and can project those entries through the existing pan/zoom transform.

## Goals / Non-Goals

- Goals: make route planning explicit, use the current bound source and latest map click, and render the selected path on the map.
- Non-goals: arbitrary remote route sources, client-authored relay sequences, revealing hidden arrays, or changing teleport execution authority.

## Decisions

- The bound interface source remains the route source. The latest valid left-clicked node is only a target candidate.
- A map click updates selection and invalidates any quote for a different target; the Auto Route button sends the existing route request. List-only interfaces retain their existing selection behavior.
- The path is derived from the server-returned ordered authorized relay identifiers plus source and target. The client never chooses relay nodes.
- Only segments whose endpoints can be safely projected in the active map dimension are drawn. Cross-dimension discontinuities use an explicit endpoint marker or localized hint rather than a fabricated line.
- Route drawing is clipped to the map viewport and uses the same map transform as node markers.
- Observer reconstruction renders the same semantic route but its controls remain inert and send no route or teleport packets.

## Risks / Trade-offs

- A relay may not be present in the currently paged map entries, so its segment cannot be projected. The UI must show a partial/unavailable-path hint while retaining the textual server quote.
- Route lines can obscure terrain or markers. Use a high-contrast narrow line, draw it below node markers, and cover it with native-scale visual tests.
- Changing map selection from immediate quoting to an explicit button changes interaction timing. Narration and button state must make the new step clear.

## Migration Plan

No persisted data migration is required. The route wire format remains unchanged unless implementation proves that existing authorized relay identifiers are insufficient.
