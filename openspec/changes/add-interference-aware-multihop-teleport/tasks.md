## Execution Rules

- Execute exactly one micro-task at a time and stop at its boundary.
- Do not begin implementation until this proposal and its product decisions are approved.
- Preserve server authority, privacy redaction, dedicated-server safety and module-owned Observer rendering.
- Each checkpoint records task ID, repository, branch, HEAD, changed files, validation, remaining risks and next task.

## Micro-tasks

### 1. Approve routing and balance contract

- [x] **Goal:** Resolve the product questions and freeze constants, optimization order and used-array lifecycle accounting.
- **Primary concept:** Product contract.
- **Read scope:** This change proposal and existing teleport timing/material specs.
- **Write scope:** OpenSpec files in this change only.
- **Focused validation:** `openspec validate add-interference-aware-multihop-teleport --strict`.
- **Done criteria:** No unresolved balance, route-selection or lifecycle-accounting ambiguity remains.
- **Stop boundary:** Stop before Java implementation.

### 2. Introduce immutable route-domain records

- [x] **Goal:** Represent ordered nodes, edges, aggregate quote and route fingerprint without changing behavior.
- **Primary concept:** Route model.
- **Read scope:** Existing quote, target and reservation records in TotemNexus.
- **Write scope:** TotemNexus route-domain classes and unit tests only.
- **Focused validation:** Compile and route-record unit tests.
- **Done criteria:** Direct routes can be represented losslessly and records enforce route bounds.
- **Stop boundary:** Stop before interference calculation.

### 3. Persist compact structure geometry

- [x] **Goal:** Preserve every scanned structural cell and its bounded existing material weight without requiring later chunk loads.
- **Primary concept:** Structure geometry snapshot.
- **Read scope:** `TeleportArrayMaterialScan`, `SpaceStructureSnapshot`, saved-data codecs and migration tests.
- **Write scope:** TotemNexus structure snapshot/codec/migration code and focused tests only.
- **Focused validation:** 11×11×11 bounds, packed round-trip, legacy snapshot fallback, rescan refresh and save-reload tests.
- **Done criteria:** Versioned relative geometry exactly represents recognized structural cells, remains server-only and survives reload.
- **Stop boundary:** Stop before route-distance calculations.

### 4. Implement whole-structure corridor geometry

- [x] **Goal:** Calculate deterministic three-dimensional point-to-segment proximity for every saved structural cell with endpoint-array exclusion.
- **Primary concept:** Interference geometry.
- **Read scope:** Route positions, dimension identifiers and compact structure geometry.
- **Write scope:** Geometry helper and unit tests only.
- **Focused validation:** 3D boundary, vertical offset, zero-length, endpoint, dimension and expanded-bounds rejection tests.
- **Done criteria:** Every eligible saved cell receives the correct fixed-point falloff without world loading.
- **Stop boundary:** Stop before applying material resistance or penalties.

### 5. Implement per-block accumulation, saturation and caps

- [x] **Goal:** Accumulate all eligible weighted structural cells and convert each array through the approved diminishing saturation function.
- **Primary concept:** Interference balance.
- **Read scope:** Material profiles, array state and corridor helper.
- **Write scope:** Interference calculator and unit tests only.
- **Focused validation:** Cell weights, 24-unit saturation baseline, idle/busy maxima, diminishing returns, signed resistance, aggregation and cap tests.
- **Done criteria:** Every cell increases contribution while no array or edge can exceed its approved maximum.
- **Stop boundary:** Stop before quote integration.

### 6. Decompose the direct quote

- [x] **Goal:** Expose fixed, target, edge, stability and speed terms while preserving current direct results.
- **Primary concept:** Quote decomposition.
- **Read scope:** `NexusSpaceUnitAuthority` quote/timing paths and callers.
- **Write scope:** TotemNexus quote code and regression tests only.
- **Focused validation:** Golden comparisons for existing direct same/cross-dimension target variants.
- **Done criteria:** All direct quotes are unchanged when interference is zero.
- **Stop boundary:** Stop before multi-edge aggregation.

### 7. Calculate one-session multi-edge duration

- [x] **Goal:** Aggregate edge terms while charging fixed preparation and final-target terms once.
- **Primary concept:** Route duration.
- **Read scope:** Decomposed quotes and route records.
- **Write scope:** Route duration calculator and unit tests only.
- **Focused validation:** One-, two-, and four-edge duration and unique speed contribution tests.
- **Done criteria:** Intermediate edges cannot repeat fixed terms or per-edge final clamp.
- **Stop boundary:** Stop before graph search.

### 8. Implement bounded deterministic route planning

- [x] **Goal:** Compare direct travel with routes of at most three relays under approved tie-breakers.
- **Primary concept:** Route search.
- **Read scope:** Saved array projection, route records and duration calculator.
- **Write scope:** Planner and planner unit/performance tests only.
- **Focused validation:** Bounds, cycles, deterministic ties, direct preference and worst-case candidate tests.
- **Done criteria:** Planning is deterministic, bounded to approved candidates and performs no chunk loads.
- **Stop boundary:** Stop before player authorization projection.

### 9. Build privacy-safe relay and interferer projections

- [x] **Goal:** Separate authorized relay candidates from anonymous interference sources.
- **Primary concept:** Authorization and privacy.
- **Read scope:** Nexus visibility/permission logic and saved array registry.
- **Write scope:** Server projection service and redaction tests only.
- **Focused validation:** Owner/friend/public/private and unauthorized-interferer GameTests.
- **Done criteria:** Private arrays can affect only an aggregate value and can never be relays or leak metadata.
- **Stop boundary:** Stop before payment and reservations.

### 10. Aggregate route payment and risk

- [x] **Goal:** Sum per-edge food/shards and compose stability, deviation and damage risk.
- **Primary concept:** Aggregate quote consequences.
- **Read scope:** Existing cost, stability and safety calculators.
- **Write scope:** Aggregate calculator and unit tests only.
- **Focused validation:** Multiple cross-dimension legs, weakest stability, worst deviation and risk cap tests.
- **Done criteria:** Aggregate quote preserves every per-edge minimum and existing safety bounds.
- **Stop boundary:** Stop before resource mutation.

### 11. Reserve all used arrays atomically

- [x] **Goal:** Acquire or roll back capacity for every unique source, relay and target.
- **Primary concept:** Multi-endpoint reservation.
- **Read scope:** `TeleportRouteReservationStore` and session start lifecycle.
- **Write scope:** Reservation orchestration and focused tests only.
- **Focused validation:** Contention, duplicate endpoints, partial failure, timeout and rollback tests.
- **Done criteria:** No failed start leaves a reservation behind.
- **Stop boundary:** Stop before countdown persistence.

### 12. Bind sessions to route fingerprints

- [x] **Goal:** Persist ordered route identity and reject stale or forged acceptance.
- **Primary concept:** Session integrity.
- **Read scope:** Quote payload, acceptance packet and teleport session state.
- **Write scope:** Server session/fingerprint code, networking contract and tests only.
- **Focused validation:** Forged, reordered, repriced, permission-changed and stale fingerprint tests.
- **Done criteria:** Client route fields are never authoritative and changed routes require refresh.
- **Stop boundary:** Stop before relay chunk tickets.

### 13. Manage bounded relay loading lifecycle

- [x] **Goal:** Acquire tickets only after acceptance for the final target and approved relay limit.
- **Primary concept:** Endpoint loading.
- **Read scope:** Existing target ticket and session cleanup paths.
- **Write scope:** Ticket lifecycle and focused server tests only.
- **Focused validation:** Success, cancellation, disconnect, timeout, failure and server-stop cleanup tests.
- **Done criteria:** Planning loads nothing and every acquired ticket is released.
- **Stop boundary:** Stop before routed teleport commit.

### 14. Commit routed travel atomically

- [x] **Goal:** Execute the accepted route transaction and apply payment/load/wear only on success.
- **Primary concept:** Routed teleport commit.
- **Read scope:** Existing teleport commit, payment, audit, cooldown and wear paths.
- **Write scope:** TotemNexus server commit path and GameTests only.
- **Focused validation:** Final landing failure, rollback, exact payment, every-used-array accounting and audit tests.
- **Done criteria:** No partial payment or lifecycle mutation occurs on failed travel.
- **Stop boundary:** Stop before client payload/UI work.

### 15. Stabilize semantic network contract

- [x] **Goal:** Define minimal route summary payloads, limits, codecs and translations.
- **Primary concept:** Client-server semantic contract.
- **Read scope:** Current Nexus Screen payloads, packet limits and protocol 6 snapshot.
- **Write scope:** TotemNexus payload/codec/translation files and codec tests only.
- **Focused validation:** Size limits, max relays, malformed payload and private-field absence tests.
- **Done criteria:** Payload exposes only approved authorized route data and aggregate interference.
- **Stop boundary:** Stop before rendering; stabilize contract before Observer consumer changes.

### 16. Update the production Nexus Screen

- [x] **Goal:** Present direct versus selected route, relay sequence, time, cost, interference and risk.
- **Primary concept:** Player route presentation.
- **Read scope:** Production map/teleport Screen and stabilized payload.
- **Write scope:** TotemNexus client Screen/assets/translations and Client GameTests only.
- **Focused validation:** Native-scale direct, relayed, costly and stale-route visual/input tests.
- **Done criteria:** Player can understand and accept the server-selected route; existing actions remain intact.
- **Stop boundary:** Stop before Observer provider changes.

### 17. Advance the module-owned Observer provider

- [x] **Goal:** Reconstruct the new Screen semantics read-only under exact `nexus` protocol 7.
- **Primary concept:** Observer compatibility.
- **Read scope:** Stabilized payload, production Screen and current protocol 6 provider.
- **Write scope:** TotemNexus provider/semantic snapshot and Observer compatibility tests only.
- **Focused validation:** Protocol negotiation, monotonic snapshots, redaction, input/action suppression and fallback tests.
- **Done criteria:** Provider matches production semantics without framebuffer data or target-authority actions.
- **Stop boundary:** Stop before end-to-end suites.

### 18. Complete server-authority GameTests

- [x] **Goal:** Prove route selection and lifecycle across realistic server state changes.
- **Primary concept:** Server integration evidence.
- **Read scope:** Completed server feature and existing Nexus GameTest harness.
- **Write scope:** TotemNexus GameTests/fixtures only, except fixes required by failing focused tests.
- **Focused validation:** Direct/relay selection, permissions, costs, capacity, invalidation, save-reload and cleanup.
- **Done criteria:** Required server-authority scenarios pass deterministically.
- **Stop boundary:** Stop before visual and multi-JVM validation.

### 19. Complete client, Observer and runtime evidence

- [x] **Goal:** Validate real Screen rendering and target/viewer/server separation.
- **Primary concept:** Production UI integration evidence.
- **Read scope:** Completed Screen/provider and existing validation harnesses.
- **Write scope:** Test fixtures/scripts/evidence only, except fixes proven necessary by failures.
- **Focused validation:** Native-scale Client GameTests, three-JVM E2E and Production Runtime probe.
- **Done criteria:** Rendering, privacy, input suppression and close cleanup pass on production paths.
- **Stop boundary:** Stop before cross-module/release review.

### 20. Perform impact, cross-module and independent review

- [x] **Goal:** Close consumer compatibility and release-readiness evidence without publishing.
- **Primary concept:** Final verification.
- **Read scope:** TotemCore, TotemObserver, TotemRemnant and TotemDiscordBridge consumers plus final TotemNexus diff.
- **Write scope:** Review fixes within authorized module ownership and validation evidence only.
- **Focused validation:** Gradle build/tests, impacted-consumer builds, strict OpenSpec validation, diff check and independent review.
- **Done criteria:** No unresolved correctness, privacy, dedicated-server, Observer or consumer regression remains.
- **Stop boundary:** Stop before commit, push or publication; those require separate authorization.

#### Latest verification — 2026-11-05

- Final independent confirmation completed on 2026-11-08 with no blocking, high or medium findings. A separate read-only reviewer verified all three repaired production call chains, server authority, cleanup, bounded work, privacy, dedicated-server isolation and consumer impact; its fresh Java 25 focused regression passed 36/36, with strict OpenSpec and diff checks clean. Together with the recorded 500/500 build and production GameTests at 7/7 and 8/8, Task 20 is complete. No commit, push, publication or archival is authorized or performed.
- Combined blocker-repair validation is complete. Java 25 `test assemble` passes with 500 tests in 89 suites and a successful jar; production route-commit GameTests pass 7/7 and cold endpoint-load GameTests pass 8/8 on Minecraft 26.3/Fabric Loader 0.19.5/Fabric API 0.160.5+26.3. Static dedicated-server/nonblocking/debug checks, consumer symbol review and strict OpenSpec validation are clean. Only a fresh independent confirmation remains before task 20 can close.
- Remaining-lifetime integrated quote admission is complete. Production derives one immutable fair-share allowance from the interface context's actual remaining ticks; capture, projection and planning consume that allowance cumulatively, and planning admission no longer resets to a fixed ten-minute window. Late-context, oversized-preplanning and no-fresh-planning-budget coverage passes, along with 34/34 adjacent manager/projection/planning/quote regressions. All three independent-review blockers now have repairs; complete validation and fresh independent confirmation remain.
- Exceptional endpoint-ticket cleanup repair is complete. A ticket-factory runtime exception now closes all partial tickets and becomes the normal `FAILED` acquisition result, allowing the existing reservation and authority failure path to release reservations, clear endpoint ownership and cancel the accepted route session. Java 25 focused lifecycle tests pass 24/24. The remaining-lifetime integrated budget blocker remains; stop before repairing it in this micro-task.
- Capacity-rejection exact-once repair is complete. The production acceptance boundary now shares one one-shot completion owner between the scheduler callback and the `submit(false)` fallback, so synchronous saturation cannot send duplicate unavailable notifications while early rejections still notify once. Java 25 focused manager coverage passes 8/8 and the combined manager/quote-job regression passes 13/13. Independent-review blockers for exceptional ticket acquisition and actual remaining-lifetime admission remain; stop before either is repaired in this micro-task.
- Fresh independent review completed on 2026-11-07 and found three medium blocking production-boundary defects, so Task 20 remains open. Capacity saturation synchronously completes unavailable and returns `false`, while `acceptTeleportRoute` also notifies from `!queued`, producing duplicate terminal notification. A throwing real endpoint-ticket factory closes partial tickets and reservations but can leave the accepted route session retained. Integrated quote deadline admission uses a fresh fixed ten-minute allowance only after unbounded-total capture/projection, rather than the interface context's remaining lifetime. Repair these as three separate micro-tasks, rerun affected/full validation, then request another independent confirmation; stop before release.
- Complete post-repair deterministic validation is green. Java 25 `test assemble` passes with 495 tests in 89 suites and produces the jar. The production route-commit GameTest passes 7/7 on the actual Minecraft 26.3/Fabric Loader 0.19.5/Fabric API 0.160.5 runtime; the immediately preceding real cold-endpoint suite remains 8/8 on the same code state. Capacity-rejection completion ownership is included in the passing manager regression. Static dedicated-server/blocking/debug checks are clean. No shared Core API, payload, Screen or Observer provider changed, so prior consumer and Nexus-specific Observer/runtime evidence remains applicable. Only the fresh independent review gate remains before task 20 can close.
- Cold-chunk endpoint-ticket GameTest is complete. A real Fabric server test first forces distinct relay and final-target 3×3 regions to become genuinely unloaded, verifies no endpoint ownership/load before route acceptance, acquires exactly two real `NexusEndpointLoad` tickets after acceptance, waits for both complete regions to become ready, releases on success and waits for both regions to unload again. Together with the existing success/cancellation/disconnect/timeout/failure/server-stop ownership cases, the focused suite passes 8/8. Stop before complete final validation or independent review.
- Geometry-epoch production wiring is complete. `NexusSpaceUnitSavedData` owns a process-monotonic epoch and a 4,096-entry server-memory LRU; every record creation/update, inactive-node purge, persistence reconstruction and migration receives a newer epoch without scanning old entries. The bounded quote pipeline captures the registry cache/epoch with its saved-state snapshot and uses it for interference calculations. Creation, location, structure/material, activation, deletion/reload invalidation and warm production quote reuse are covered; affected route/interference and SavedData regression suites pass. Stop before cold-chunk GameTest or final validation.
- Bounded edge-geometry cache implementation is complete but deliberately not enabled in production yet. A server-thread-only access-order LRU stores raw per-interferer geometry under directed edge, interferer UUID, global geometry epoch and formula version. Hits still apply the current busy state; misses publish only when a complete, current calculation is accepted through `result()`, so abandoned/partial/stale work cannot populate the cache. Focused and route/interference regression tests pass. Stop before geometry-epoch persistence/mutation wiring.
- Dense-work deadline repair is complete: exact interference calculation stops as soon as the signed-resistance result reaches the immutable 120-tick cap. Projection publication records conservative capture/projection and per-edge cold-work bounds. Planning retains the distance/UUID relay order but admits the largest prefix whose resolver, finalizer, spatial traversal, array/cell evaluation and route comparisons fit the fair ten-minute budget; a direct cold bound that cannot fit fails unavailable before resolver work. Maximum geometry admits two relays, while sparse inputs retain all 16. Focused and full route/interference unit suites pass. Stop before cache and geometry-epoch implementation.
- The user approved a bounded repair sequence after the fresh independent review found that spatial-index lookup itself performs uncounted work and that capacity rejection can synchronously complete before returning `false`. Execute one micro-task at a time: (1) make bucket/array lookup resumable and budgeted; (2) add exact edge-cap saturation plus deterministic relay admission for the fair deadline; (3) add a server-only bounded edge-geometry LRU keyed by a global geometry epoch, with all relevant saved-node mutations invalidating by epoch; (4) make rejected submission ownership unambiguous so request boundaries notify exactly once; (5) add a cold-chunk endpoint-ticket GameTest; (6) rerun complete validation and request a new independent review.
- Cache correctness contract: entries contain only raw server-private per-interferer geometry influence; current busy/cooling state is applied per contribution and endpoint resistance after aggregation. Node creation, deletion, movement, dimension change, structure/material refresh, activation change and saved-data reload/migration advance the geometry epoch. Epoch mismatch is a miss, mutation never scans the cache, and partial/cancelled/stale calculations are never inserted.
- Spatial-query budgeting repair is complete: interference calculation now consumes a source cursor whose individual work units cover X-bucket traversal, Z-bucket traversal and array inspection before the existing per-cell work. Opening a query performs only bounded range setup and creates no candidate list. Focused projection/interference tests and the production 16-relay planning deadline test pass. Stop before deadline admission, saturation or cache implementation.
- Task 19's Nexus-specific protocol-7 Client GameTest, packaged runtime and three-JVM evidence was checked against the Observer validation record and artifacts. The user explicitly excludes other modules' Observer repairs from this work.
- Post-repair deterministic validation is complete: Java 25 `test assemble` passes with 484/484 tests, and the stabilized production route-commit GameTest passes 7/7. Strict OpenSpec/static/whitespace checks pass. The two review repairs do not alter shared consumers, Observer providers, payload codecs or client rendering, so their immediately preceding passing evidence remains applicable. Task 20 now has only the fresh independent read-only review gate left.
- Terminal failure delivery repair is complete: connected route jobs now publish exactly one unavailable completion for invalidation, scheduler rejection, work/result exceptions and bounded-work violations; immediate request rejection also sends one unavailable payload. Superseded jobs remain silent because the replacement owns the current reply, while disconnect/server-stop cleanup is also silent. Fifteen focused scheduler/quote/handler/payload tests pass. Task 20 now requires complete post-repair validation and a fresh independent review before closure.
- Spatial-index/deadline repair is complete: projection publication now builds a private dimension-scoped bucket index, per-edge interference queries reject distant arrays before compact-cell work, and production planning deterministically shortlists 16 of the at-most-128 authorized projected relays. Focused Java 25 projection/planning/interference tests pass, including maximum legal relay liveness within the interface deadline budget. At that checkpoint, terminal failure delivery and final validation/review remained open.
- Independent review was completed and found two blocking issues, so task 20 remains open: the required dimension-scoped spatial index is absent and legal dense inputs may not finish before the interface deadline; route-job invalidation/exception paths can terminate without delivering unavailable cleanup, leaving the UI pending. Repair these as two separate micro-tasks, rerun impacted validation, then obtain a fresh independent review. Existing 481/481 unit tests, 7/7 route-commit GameTests and Nexus Observer evidence remain valid but do not cover these findings.

#### Verification checkpoint — 2026-11-04

- Observer task 19 is explicitly deferred by the user, not passed or waived.
- Task 20 is blocked by missing production integration in Nexus itself: map payloads carry no route summaries, the route-acceptance payload has no registration/receiver, and the planner/session/commit components are not called by the live authority flow.
- Existing checks on tasks 1–18 record prior component milestones; they must not be interpreted as proof that production multi-hop teleport works. In particular, task 18's component-oriented GameTests do not establish the live packet-to-commit path.
- See `verification-checkpoint.md` for source evidence, validation results, remaining gates and the bounded next repair task. Do not mark task 20 complete or publish from this checkpoint.
- Quote-generation repair is now in progress: resumable deterministic planner enumeration is implemented as a prerequisite. Saved-state/interference work budgeting and production map quote wiring remain pending; the new iterator is not itself a complete server-tick scheduler. Task 20 stays unchecked.
- The next prerequisite adds resumable per-cell interference evaluation, including budgeted checks of rejected arrays. Saved-registry snapshot capture, scheduling and production quote delivery remain pending; neither the synchronous helper nor snapshot construction is a tick-time bound.
- Registry capture now has a budgeted, paged snapshot path and mutation invalidation. Incremental privacy-safe projection of those records, scheduling and live quote delivery remain pending; task 20 stays unchecked and the existing synchronous collectors must not be wired directly into live ticks.
- Privacy-safe projection now has a budgeted path with capped authorized relays, private paged interferers and invalidation guards. Real input epochs, per-edge quote preparation, scheduling and live map delivery remain pending. This is still prerequisite work, not a completed multi-hop runtime.
- Per-route edge preparation is now resumable and budgeted through quote resolution, private interference and final aggregation. A server tick scheduler, real quote/revision adapters and live map/session/commit integration remain pending; task 20 stays unchecked.
- The planning cursor now prepares each unique authorized directed edge once, caches legal/illegal results and then performs bounded route enumeration. Production tick ownership, stable saved-state adapters, cancellation and live map/session/commit delivery remain pending; task 20 stays unchecked.
- The Nexus server lifecycle now owns bounded per-player planning work with fair tick budgets, replacement and cleanup. No live authority submits work yet; registry/projection composition, stable state adapters and map/session/commit delivery remain pending. Task 20 stays unchecked.
- Registry capture, privacy projection and cached planning now run as one bounded quote job under the lifecycle manager's shared tick allowance. A live server-state adapter and submission entry point are still absent, so map/session/commit delivery is not yet production-connected and task 20 stays unchecked.
- A live Nexus server-state adapter now constructs and submits bounded route quotes, applies interface-specific relay authorization, invalidates reservation changes and revalidates resources/selected relays before delivery. It is not yet invoked by the map payload path; route-summary delivery and acceptance/session/commit wiring remain pending, so task 20 stays unchecked.
- The production map now requests a bounded quote only for the client-selected target and applies the server response to the existing route UI. Successful results retain the exact server binding for later acceptance; unavailable results fail closed. Route acceptance and routed countdown/commit are still disconnected, so task 20 stays unchecked.
- The accepted target/fingerprint now enters the production routed lifecycle: bounded re-quote, atomic reservations, bounded endpoint tickets, one aggregate countdown, landing search, final bounded re-quote and atomic payment/teleport/cooldown/wear commit. The dedicated live non-Observer packet-to-teleport validation and final review are still open, so task 20 stays unchecked.
- The non-Observer production authority flow now has a passing focused server GameTest: a stale player-source fingerprint is rejected without reservation/ticket state, then a fresh quote is accepted through countdown, landing, cleanup and cooldown recovery. Deferred task 19 evidence plus impacted-consumer and independent final review remain open, so task 20 stays unchecked.
- Non-Observer consumer impact review is complete: TotemCore, TotemDiscordBridge and TotemRemnant preserve their existing shared contracts and each passed Java 25 `test assemble` without source changes. TotemObserver and its client/three-JVM/runtime gates remain explicitly deferred, so tasks 19 and 20 stay unchecked.
- Nexus server final diff review found no additional defect: packet authority, codec limits, dedicated-server isolation, bounded tick work, privacy and cleanup match the approved design and prior passing tests. No non-Observer work remains; deferred Observer/client/three-JVM/runtime evidence is now the only implementation-validation gate before tasks 19 and 20 can close.
