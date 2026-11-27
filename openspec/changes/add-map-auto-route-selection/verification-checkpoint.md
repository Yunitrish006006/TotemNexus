## Verification checkpoint

- Task ID: `add-map-auto-route-selection`.
- Repositories touched: `TotemNexus` only.
- Branch: `master`.
- Starting HEAD: `6acfe05c6ee6a33d379df6ba666fe63a3ce9f9be`.
- Files changed by this work: the approved OpenSpec change; `NexusSpaceUnitMapScreen`; `NexusMapRoutePath` and its unit test; Nexus map and Observer Client GameTests; four `assets/totem` locale files; and the locale parity test.
- Preserved pre-existing changes: `NexusSpaceUnitAuthority.java` and `NexusInterfaceLifecycleGameTest.java` were already modified and were not edited by this work.

### Validation

- `openspec validate add-map-auto-route-selection --strict`: passed before implementation; final rerun required after this checkpoint update.
- Java 25 focused route-path unit test plus client compilation: passed.
- Java 25 `compileGametestJava`: passed.
- After confirming bound-source routing, Java 25 focused unit tests and
  `compileGametestJava` passed again. Client coverage now also asserts that
  right-click favorite toggles and keyboard navigation cannot become the Auto
  Route target; only a valid left-click can do so.
- Java 25 `test assemble compileGametestJava`: passed; 503 unit tests passed and packaging completed.
- Full Java 25 `build` reached `All 318 required tests passed`; the GameTest process then remained in test-world shutdown after several minutes and was interrupted, so the aggregate `build` exit code is not claimed.
- Map-focused Client GameTest launched against the actual configured Minecraft 26.3, Fabric Loader 0.19.5, and Fabric API 0.160.5. It was blocked by the host graphics stack: OpenGL could not obtain a matching GLX visual, Vulkan fallback later lost its swapchain/device during Observer screen resizing. A software-rendering retry still selected the same NVIDIA Vulkan device and was stopped before duplicating the known failure.
- A subsequent Xvfb retry entered the real map Client GameTests and created
  several test worlds, but the same Observer screen transition lost the Vulkan
  swapchain/device (`VK_ERROR_DEVICE_LOST`) before the suite could finish.
- Consumer review found no changed shared API, packet codec, persisted state, event, or Observer semantic payload. TotemObserver already accepts Nexus protocol 7; TotemCore, TotemDiscordBridge, and TotemRemnant do not consume the new Nexus-owned helper or client state. Consumer repositories were not written or built because the authoritative scope permits writes only under TotemNexus; TotemObserver also has unrelated dirty work on another feature branch.

### Remaining risks

- Task 4.4 remains open: native Client GameTest completion, dedicated three-JVM E2E, and Production Runtime validation have not passed in this environment.
- The new direct and relayed screenshot assertions compile but did not complete because the graphics device failed first.
- No commit, push, release, or publication was performed.

### Next task

- Run task 4.4 on a host with a stable GLX or Vulkan display, then execute the Nexus-focused TotemObserver three-JVM and Production Runtime gates without modifying the Observer repository's unrelated dirty branch. If all pass, mark task 4.4 complete and archive only after release/deployment policy permits it.
