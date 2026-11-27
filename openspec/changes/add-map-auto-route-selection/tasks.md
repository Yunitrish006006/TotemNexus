## 1. Map interaction and route request

- [x] 1.1 Track the most recently clicked valid map destination independently from stale route results.
- [x] 1.2 Add a localized Auto Route button with correct enabled, pending, unavailable, narration, and compact-layout states.
- [x] 1.3 Send the existing server-authoritative route request only for the bound source and latest clicked target; preserve list-only interface behavior.

## 2. Route visualization

- [x] 2.1 Derive an ordered display path from the bound source, server-returned authorized relays, and target.
- [x] 2.2 Render clipped route segments through the existing map pan/zoom projection below node markers.
- [x] 2.3 Represent cross-dimension or missing/paged-out path portions without fabricating coordinates or exposing hidden nodes.

## 3. Observer and privacy

- [x] 3.1 Keep Observer rendering framebuffer-free and suppress the new button's mouse, keyboard, lifecycle, and packet mutation paths.
- [x] 3.2 Verify the existing semantic payload is sufficient; bump the exact protocol only if its shape must change and retain incompatible-provider fallback.

## 4. Validation

- [x] 4.1 Add focused unit coverage for click history, button state, ordered path derivation, clipping, missing relays, and dimension discontinuities.
- [x] 4.2 Add native-scale Client GameTest screenshots for direct, relayed, panned/zoomed, cross-dimension, pending, and Observer read-only states.
- [x] 4.3 Run module unit tests and Gradle build with Java 25.
- [ ] 4.4 Run the affected client GameTests, dedicated three-JVM E2E, and Production Runtime validation.
- [x] 4.5 Inspect TotemCore, TotemObserver, TotemRemnant, and TotemDiscordBridge consumers and record that no shared contract regressed.
