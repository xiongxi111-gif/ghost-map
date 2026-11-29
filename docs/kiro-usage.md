# How We Used Kiro & Spec-Driven Workflows

This document gives an honest, concrete account of how the `/.kiro` spec, steering, hook, and MCP configuration drove Ghost Map from M0 through M6.

## 1. Surfaces & Workflow (Honest Account)

- **Repository-committed Kiro artifacts (`/.kiro/`)**: All requirements, architectural design, ordered milestone tasks, steering rules, hook definitions, and MCP registration live in `/.kiro/` and are tracked in git (never gitignored):
  - `/.kiro/specs/ghost-map-core/requirements.md` (11 EARS requirement groups)
  - `/.kiro/specs/ghost-map-core/design.md` (4-layer architecture, canonical IDs, noisy-OR confidence algebra, join rules R01–R10, draft 2020-12 transaction card schema, 11 MCP tools, séance room UI spec)
  - `/.kiro/specs/ghost-map-core/tasks.md` (ordered milestones M0–M6)
  - `/.kiro/steering/{product,structure,tech}.md`
  - `/.kiro/hooks/{pbt-on-save,clean-room-guard,snapshot-regen}.json`
  - `/.kiro/settings/mcp.json`
- **Execution transparency across M0–M6**: The core analysis engine (M0–M3: model, fixture, L1–L4 layers, R01–R09 join rules, probe agent, workloads) and M4–M6 (Task 14.5 four-layer join, R10 roles/aspects, CardBuilder, full 11-tool stdio MCP server, Vite/React/Cytoscape séance room, GitHub Pages deploy, reproducible benchmark) were implemented strictly in task-list order against the `/.kiro` spec and verified on Temurin JDK 25 and Node 24 via `./mvnw -B verify`, `fixtures/haunted-house`, `npm test`, `npm run build`, and live stdio MCP checks.
- **No fabricated UI claims**: We do not claim or show a mocked Kiro IDE screen in our demo script; the demo uses a real stdio MCP client (`scripts/demo-mcp-session.mjs` or MCP Inspector) talking directly to `ghostmap-mcp/target/ghostmap-mcp-all.jar` alongside the live séance room web app.

## 2. Spec-Driven Development vs. Exploratory Iteration

- **Spec-driven (correctness-critical core)**:
  - **Requirement 5.8 → Monotone noisy-OR confidence**: Writing the monotonicity acceptance criterion up front forced all penalties (e.g. R09 stale-build penalty) to apply to individual layer weights *before* noisy-OR combination, never after.
  - **Requirement 5.6 → Conservation of runtime pairs**: Every observed runtime pair must land in exactly one `CONFIRMED` or `PHANTOM` edge—verified by `jqwik` property tests and checked numerically on Petclinic traces.
  - **Requirement 7.4 & 7.6 → Explicit gaps & JSON Schema validation**: `CardBuilder` validates every serialized card against the bundled draft 2020-12 schema (`/schema/card-v1.json`) and surfaces `UNRESOLVED` dynamic sites in `gaps` instead of silently omitting them.
  - **Requirement 8.1–8.4 → Read-only stdio MCP with truncation & structured errors**: Every tool returns `snapshotId` and `codeVersion` plus structured errors (`NOT_FOUND`, `AMBIGUOUS`, `STALE_SNAPSHOT`, `TOO_LARGE`, `INVALID_ARGUMENT`) and enforces both `maxResults` and UTF-8 `maxResponseBytes`.
- **Exploratory iteration (presentation & glue)**:
  - Séance room dark theme palette (candle amber, ectoplasm green, WCAG AA contrast), Cytoscape edge styling, and responsive 3-pane layout were iterated visually while keeping the snapshot→view-model transforms pure and `fast-check` tested.

## 3. Steering (`/.kiro/steering/`)

- **`product.md`**: Enforced the clean-room rule (public open-source targets only; zero proprietary inputs) and honesty rules (measure static recall strictly over exercised code; never label our own AST-only baseline after a third-party product).
- **`structure.md`**: Enforced strict layer isolation (`SourceLayer`, `BytecodeLayer`, `WiringLayer`, `RuntimeLayer` never import each other—all reconciliation happens inside `JoinPolicy` rules R01–R10).
- **`tech.md`**: Pinned Java 25 (with `--release 17` for `ghostmap-probe`), Maven multi-module layout, `jqwik` for JVM property tests, and Vite/React/Cytoscape + `fast-check` for `web/`.

## 4. Hooks (`/.kiro/hooks/`)

- **`pbt-on-save.json`** (`PostFileSave`): Runs `./mvnw -q -pl ghostmap-model,ghostmap-core -am test -Dtest=*Properties` when model/join/card sources are edited.
- **`clean-room-guard.json`** (`PreToolUse` on `write`): Invokes `./scripts/clean-room-guard.sh` against an optional out-of-repo private denylist (`~/.ghostmap/denylist.txt`) to prevent accidental leakage of private identifiers.
- **`snapshot-regen.json`** (`Stop`, with user confirmation): Offers to run `./scripts/regen-snapshot.sh fixtures/haunted-house` after an agent turn.

## 5. MCP Integration (`/.kiro/settings/mcp.json`)

Ghost Map itself is a read-only stdio MCP server registered in `/.kiro/settings/mcp.json`:

- Command: `java -jar ghostmap-mcp/target/ghostmap-mcp-all.jar --snapshot snapshots/haunted-house.ghostmap.json`
- All 11 read-only tools are registered and auto-approved: `ghostmap_status`, `find_symbol`, `get_callees`, `get_callers`, `get_edge_evidence`, `list_entrypoints`, `get_transaction_card`, `list_unresolved`, `blind_spot_report`, `explain_path`, and `who_injects`.
- Verified live over stdio JSON-RPC via `scripts/demo-mcp-session.mjs` (confirming XML `parent` inheritance `ancestralEcho -> echoTemplate` in `who_injects`, 8-hop `HauntedHouseTour#visit` card reaching `x:jdbc:spirits`, and all 5 explicit unresolved sites including `ReflectiveInvoker#invoke` with its linked runtime phantom).

## 6. Property-Based Testing (`jqwik` + `fast-check`)

- **JVM (`jqwik`)**:
  - `CanonicalIdProperties`: `parse(format(id)) == id` across types, methods, fields, beans, entries, externals, and sites (including inner/anonymous classes and array descriptors).
  - `ConfidenceProperties`: noisy-OR order-independence, `[0, 1)` bounds, and monotonicity.
  - Join-rule `*Properties` suites (`R01`–`R09`): order-independence under shuffled `LayerFacts`, determinism, idempotence, conservation of runtime pairs, and no silent drops of dynamic dispatch sites.
  - `CardBuilderProperties`: every hop's `viaEdge` exists in the snapshot, `seq` is a valid BFS topological order, and every gap's site lies within a hop's method.
- **Frontend (`fast-check` + `Vitest`)**:
  - `web/src/model/viewModel.test.ts`: 6 properties verifying Cytoscape referential integrity, AST-only L1 purity & exact edge-partition conservation, no silent drop of `UNRESOLVED` edges (explicit `ghost:*` nodes), permutation determinism, monotone confidence opacity in `[0.25, 1.0]`, and GitHub line URL safety.

## 7. What Worked, What Didn't

- **What worked well**:
  - Having `fixtures/haunted-house/ground-truth.json` from M0 caught wiring and join regressions immediately (e.g., Task 14.5 surfaced that L3 `BINDS`/`INJECTS` edges were not yet emitted into snapshots, and Task 19 surfaced that `CardBuilder.isFrameworkInternal` collapsed `org.springframework.samples.*` under `org.springframework.*` until we exempted `org.springframework.samples.`).
  - Symmetric AST-only vs Ghost Map benchmarking (`bench/run.sh`) prevented inflated claims and made framework-driven runtime phantoms (Hibernate/Thymeleaf getters on `spring-petclinic`) visible as real data.
- **Friction & workarounds**:
  - `jtreesitter` required external native libraries in CI, so L1 used the spec-permitted `bonede/tree-sitter-ng` fallback with bundled natives.
  - On Windows hosts with non-ASCII user profile paths, JVMTI `-javaagent` and Mockito's dynamic self-attach fail when temp/agent paths contain non-ASCII characters; `bench/run.sh` works around this cleanly by staging the agent jar and temp directory under `C:\Temp` and pre-attaching `byte-buddy-agent`.
  - Spring Boot's `spring-javaformat` / `checkstyle` plugins fail on Windows CRLF checkouts; `bench/run.sh` skips style plugins (`-Dcheckstyle.skip=true -Dspring-javaformat.skip=true`) without modifying target source files.
