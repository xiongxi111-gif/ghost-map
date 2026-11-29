# Ghost Map — Project Description (Kiroween 2026 · Frankenstein Category)

## Tagline
**Your agent's map is haunted.** An evidence-graded, four-layer call and Spring wiring graph for Java codebases—built for AI coding agents over MCP and humans in a dark "séance room" web UI.

## Inspiration
AI coding agents typically navigate large codebases using source-text maps: grep, embeddings, or tree-sitter syntax trees. In real enterprise Java and Spring applications, source-text maps fail in the exact places that matter most:

- **Lombok & generated members** (`@Data`, `@RequiredArgsConstructor`) exist in compiled bytecode but never appear as method declarations in `.java` source.
- **Interface & virtual dispatch** (`ownerRepository.findById(id)`) cannot be resolved from syntax alone—Spring's XML `<beans>`, `parent` bean inheritance, `@Qualifier`, `@Primary`, and Spring Data proxy repositories decide what actually runs.
- **Dynamic dispatch** (`ctx.getBean(var)`, `Method.invoke`, string-keyed handler registries) is invisible to static syntax analysis.

When a source-only map misses those edges silently, an AI agent does not know what it does not know. Ghost Map treats **uncertainty as first-class data**.

## What It Does
Ghost Map stitches together **four independent analysis layers** that were never meant to share a body—our **Frankenstein** architecture—using one deterministic join policy (`R01`–`R10`):

1. **L1 Source (`SourceLayer`, tree-sitter)**: parses `.java` files for declarations, call sites, file:line locations, and string literals at dynamic dispatch sites.
2. **L2 Bytecode (`BytecodeLayer`, ASM)**: reads `.class` files and JARs without class loading to recover Lombok/generated members (`generated=true`), exact `invoke*` JVM descriptors, type hierarchies, annotations, branch counts, and dynamic call sites.
3. **L3 Wiring (`WiringLayer`, StAX + ASM)**: resolves Spring XML `<beans>` (including `<beans profile="...">`, `parent` inheritance, `ref`, `import`, aliases, `<mvc:view-controller>`) plus annotation stereotypes, `@Bean`, `@Qualifier`, `@Primary`, and Spring Data `Repository` proxy beans.
4. **L4 Runtime (`ghostmap-probe`, Byte Buddy `--release 17` Java agent)**: records real caller→callee pairs and dispatch kinds from a target JVM under a workload without writing to target stdout.

Every edge in the merged snapshot (`ghostmap.snapshot/v1`) carries **provenance** (which layers observed it), **monotone noisy-OR confidence** in `[0, 1]`, **join rule IDs**, and **per-layer evidence**. Unresolvable dynamic call sites become explicit **`UNRESOLVED` ("ghost") edges**; runtime calls with no static counterpart become **`PHANTOM` edges** tracked in an honest **Blind-Spot Report**.

On top of the snapshot, Ghost Map provides:
- **Schema-validated Transaction Cards (`ghostmap.card/v1`)**: entry point → controller → service → DAO → DB/external hops with attached aspects (`@Transactional`, `DB_ACCESS`, `BRANCH`, etc.), explicit `UNRESOLVED` gaps, code version (`commit`, `dirty`, `classHash`), and clickable GitHub line links.
- **11 Read-Only Stdio MCP Tools (`ghostmap-mcp`)**: `ghostmap_status`, `find_symbol`, `get_callees`, `get_callers`, `get_edge_evidence`, `list_entrypoints`, `get_transaction_card`, `list_unresolved`, `blind_spot_report`, `explain_path`, and `who_injects`—with byte/count truncation and structured errors (`NOT_FOUND`, `AMBIGUOUS`, `STALE_SNAPSHOT`, `TOO_LARGE`, `INVALID_ARGUMENT`).
- **The Séance Room Web UI (`web/`, Vite + React + Cytoscape.js)**: static GitHub Pages app with entry list, provenance-styled graph, transaction card & evidence inspector, clickable GitHub line links, `prefers-reduced-motion` support, and a live **AST-only (L1) ↔ Ghost Map (4 layers)** toggle.

## Measured Benchmark Results (`./bench/run.sh`)
All numbers come from real, reproducible runs of `./bench/run.sh` at pinned commits (`bench/results.md`):

- **Ground Truth A — `fixtures/haunted-house` (12 hand-labelled edges across 9 causes: Lombok, `@Qualifier`, XML `parent`, constant/variable `getBean`, reflection, handler registry, `@Transactional` proxy, JDBC)**:
  - **AST-only (L1)**: `0 / 12` (0.00%) — 12 silent misses.
  - **Ghost Map (4 layers)**: **`12 / 12` (100.00%) handled** — **10 predicted** (confirmed by runtime where exercised) + **2 dynamic sites honestly flagged `UNRESOLVED`** (`BeanSummoner#summonChosen` and `ReflectiveInvoker#invoke` with linked runtime `PHANTOM`), **0 silent misses**.
- **Ground Truth B — Pinned Public Petclinic Test Suites (exercised code only; never extrapolated)**:
  - **`spring-framework-petclinic` (`d980667`, `--spring-profile jdbc`)**: 84 AST-only edges → 977 4-layer edges; main-scope exercised recall `66 / 136` (**48.53%**) AST-only → `69 / 136` (**50.74%**) Ghost Map static; **13** explicit `UNRESOLVED` injection sites across overlapping profiles; 348 runtime phantoms across all 417 recorded pairs (16.55% all-pairs recall when `test-classes` is excluded symmetrically).
  - **`spring-petclinic` (`500158f`, Spring Boot + Spring Data JPA)**: 64 AST-only edges → 1,108 4-layer edges; main-scope exercised recall `37 / 290` (**12.76%**) AST-only → `40 / 290` (**13.79%**) Ghost Map static; **250** main-scope framework/Hibernate/Thymeleaf runtime phantoms surfaced transparently as `PHANTOM` edges rather than silently hidden.

## How We Built It
- **Spec-first in `/.kiro/`**: EARS requirements, formal design, ordered milestones, steering rules, hooks, and MCP settings.
- **Property-based testing end-to-end**: `jqwik` properties on canonical JVM IDs, confidence algebra, join rules R01–R09 (order-independence, monotonicity, bounds, runtime conservation, idempotence), and transaction cards, plus `fast-check` properties on the React/Cytoscape view-model transforms.
- **Pre-existing code**: **None.** Every line of Ghost Map and its `haunted-house` fixture was written from scratch during Kiroween 2026 using only declared open-source dependencies (Apache-2.0 / MIT / BSD / EPL).

## Links
- **Repository (Apache-2.0)**: `https://github.com/xiongxi111-gif/ghost-map`
- **Live Séance Room (GitHub Pages)**: `https://xiongxi111-gif.github.io/ghost-map/`
- **Benchmark Report**: `bench/results.md`
- **Demo Storyboard**: `docs/demo-script.md`
- **Kiro Usage Notes**: `docs/kiro-usage.md`
