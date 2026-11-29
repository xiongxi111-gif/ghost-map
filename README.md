# 👻 Ghost Map

**An evidence-graded map of Java/Spring codebases for AI coding agents.**

> Kiroween 2026 · Category: **Frankenstein** — four analysis techniques that were never meant to share a body
> (a tree-sitter parser, a JVM bytecode reader, a Spring wiring resolver, and a live JVM probe), stitched
> together by one *join policy* and brought to life for agents through MCP.

Status: **M0–M5 and benchmark/docs complete** (four-layer join R01–R10, schema-validated transaction cards, full 11-tool stdio MCP server registered in `.kiro/settings/mcp.json`, Vite/React/Cytoscape séance room with 3 published demo targets and GitHub Pages workflow, and reproducible benchmark `bench/run.sh` / `bench/results.md`). **Pre-existing code: none.** All code in this repository was written from scratch during the
Kiroween submission period. Demos use public open-source Java projects only.

---

## The problem

AI coding agents navigate codebases with maps that are built from **source text**: grep, embeddings, or a
tree-sitter syntax tree. In enterprise Java that map has holes in exactly the places that matter:

| What the source text says | What actually runs |
|---|---|
| `orderService.place(o)` on an interface | One of N implementations, chosen by Spring wiring |
| `@Data class Owner` (Lombok) | Getters/setters that exist only in bytecode |
| `<bean parent="baseDao">` in XML | Inherited properties and injected collaborators |
| `ctx.getBean(name)`, reflection, string-keyed handler registries | Targets known only at runtime |

An agent that trusts a source-only map **doesn't know what it doesn't know**. It will confidently
"trace" a call path that skips a hop, or edit the wrong implementation.

## The idea

Ghost Map builds the map from **four layers of evidence** and tells the agent how much to trust every edge.

| Layer | Technique | Catches |
|---|---|---|
| L1 Source | tree-sitter Java AST | declarations, call sites, file:line, comments, string literals |
| L2 Bytecode | ASM class-file analysis | Lombok/generated members, synthetic bridges, inheritance, real `invoke*` owner/descriptor |
| L3 Wiring | Spring XML + annotation resolver | `ref`/`property`, `parent` bean inheritance, `@Autowired`/constructor injection, `@Qualifier`/`@Primary` |
| L4 Runtime | Java agent probe | caller→callee pairs that really executed under a workload |

A **join policy** merges the layers into one graph. Every edge carries:

- **provenance** — which layers saw it (`AST`, `BYTECODE`, `WIRING`, `RUNTIME`)
- **confidence** — a score in [0,1] derived from the provenance by explicit, tested rules
- **evidence** — file:line, class-file offset, XML location, or runtime sample counts

Dynamic dispatch the static layers can't resolve (`getBean(var)`, reflection, string-keyed registries) becomes
an explicit **unresolved edge** ("a ghost"), never a silent gap. Runtime calls that no static layer predicted are
reported as **phantom edges**, and their share is the map's measured blind spot.

On top of the graph, **transaction cards** answer the question agents and humans actually ask:
*"what happens when this endpoint is called?"* Entry → controller → service → DAO/DB or external call, with
file:line evidence for each hop, aspects (external calls, config keys, branches, transactions) attached to
nodes, and the code version (git commit + build hash) the card was computed from.

Everything is exposed to agents through an **MCP server**, and a small haunted web UI ("the séance room")
lets humans explore the graph and cards — deployed via GitHub Pages at
[https://xiongxi111-gif.github.io/ghost-map/](https://xiongxi111-gif.github.io/ghost-map/) with published four-layer
snapshots and transaction cards for all three demo targets (`haunted-house`, `spring-petclinic`, and
`spring-framework-petclinic`).

## How Ghost Map compares (honest version)

We checked each project's public docs on 2026-11-14. These are complementary tools; several of them are
excellent at things Ghost Map does not try to do.

| Tool | What it does (per its docs) | Where Ghost Map differs |
|---|---|---|
| [Aider repo map](https://aider.chat/docs/repomap.html) | Builds a concise map of key classes/functions and signatures (tree-sitter), ranks it with a graph-ranking algorithm over file dependencies, and fits it to a token budget for the LLM. | Repo map is a *context-selection* tool over source symbols. It does not model call edges with evidence, Spring wiring, bytecode-only members, or runtime calls. Ghost Map is a call/wiring graph with per-edge confidence. |
| [Code-Graph-RAG](https://github.com/vitali87/code-graph-rag) | Tree-sitter-based multi-language knowledge graph in an embedded graph DB; opt-in compiler frontends (incl. `javac` for Java); `cgr trace` merges runtime-observed calls; natural-language Q&A and editing; MCP server. MIT. | Closest neighbour — it already combines tree-sitter, a compiler frontend and runtime traces. Ghost Map is deliberately narrower and deeper for **JVM/Spring**: a **bytecode** layer (post-Lombok, post-annotation-processing), a **Spring wiring** layer (XML `ref`/`parent`/profiles, annotations, Spring Data repositories) that resolves interface calls to wired beans, **graded confidence + provenance on every edge**, explicit unresolved/phantom edges with a **blind-spot report**, and **transaction cards**. As of our doc check on 2026-11-14 we did not find Spring wiring or per-edge confidence in its README; our benchmark measures Ghost Map solely against our own `--ast-only` baseline rather than claiming a head-to-head run against external tools. |
| [SCIP](https://github.com/sourcegraph/scip) / [scip-java](https://github.com/sourcegraph/scip-java) / [LSIF](https://microsoft.github.io/language-server-protocol/specifications/lsif/0.6.0/specification/) · [Sourcegraph precise navigation](https://sourcegraph.com/docs/code-search/code-navigation/precise_code_navigation) | Language-agnostic code-intelligence index formats (SCIP is protobuf-based; LSIF is its predecessor) powering go-to-definition, find-references and find-implementations. scip-java builds the index with the compiler. | Compiler-precise **symbol/reference** data, but no notion of which implementation Spring wires in, no runtime calibration, no confidence, no transaction-level view. Ghost Map could *import* SCIP as an extra evidence layer later (stretch goal). |
| [CodeQL](https://codeql.github.com/docs/) ([Java guide](https://codeql.github.com/docs/codeql-language-guides/codeql-for-java/)) | Semantic analysis engine: extracts a relational database from a build and lets you query code as data (QL), mainly for security/dataflow analysis. Licensing restricts use to OSS/research unless licensed ([CLI license](https://github.com/github/codeql-cli-binaries/blob/main/LICENSE.md)). | Very powerful static analysis, but a query language for humans/security teams, not a confidence-graded navigation map for agents; no runtime calibration layer. Ghost Map is permissively licensed and agent-first. |
| [OpenLineage](https://openlineage.io/docs/) | Open standard for **data** lineage: a model of jobs, runs and datasets with extensible "facets", emitted by schedulers and data frameworks. | Different domain (data pipelines, not code call graphs). We borrow two ideas: *facets* for attaching aspects to nodes, and *run-level provenance* for recording where each fact came from. |

**What we measured (reproducible via `./bench/run.sh`).** We compare Ghost Map against our own **AST-only** baseline
(`--ast-only`, L1 tree-sitter source parsing—never mislabelled as a third-party product) on pinned commits. Full
inputs, commits, snapshot hashes, and caveats are published in [`bench/results.md`](bench/results.md):

| Benchmark | AST-only (L1) | Ghost Map (4 layers) | Notes |
|---|---:|---:|---|
| Ground Truth A — `fixtures/haunted-house` (12 hand-labelled edges, 9 causes) | **0 / 12** (0.00%, 12 silent misses) | **12 / 12** (100.00% handled: 10 predicted + 2 flagged `UNRESOLVED`, 0 silent misses) | Recovers Lombok, `@Qualifier`, XML `parent`, constant `getBean`, registry, proxy, JDBC; flags variable `getBean(var)` and `Method.invoke` (`UNRESOLVED` + linked `PHANTOM`) |
| Ground Truth B1 — `spring-petclinic` (`500158f`, exercised code only) | 64 edges; **37 / 290 (12.76%)** main-scope exercised recall (37/746 = 4.96% all pairs) | 1,108 edges; **40 / 290 (13.79%)** main-scope exercised recall (40/746 = 5.36% all pairs) | Surfaces 250 main-scope Hibernate/Thymeleaf/Spring MVC runtime phantoms honestly |
| Ground Truth B2 — `spring-framework-petclinic` (`d980667`, `--spring-profile jdbc`, exercised code only) | 84 edges; **66 / 136 (48.53%)** main-scope exercised recall (66/417 = 15.83% all pairs) | 977 edges; **69 / 136 (50.74%)** main-scope exercised recall (69/417 = 16.55% all pairs) | Flags **13** explicit `UNRESOLVED` injection sites across overlapping profiles |

> **Honesty caveat:** Petclinic recall is measured strictly over pairs exercised by each project's Maven test suite
> (indexing `src/main/java` and `target/classes` symmetrically) and must not be extrapolated to un-exercised code.

See [`docs/project-description.md`](docs/project-description.md) for the full English project overview and
[`docs/demo-script.md`](docs/demo-script.md) for the ≤3:00 demo storyboard.

## Demo targets (public, Apache-2.0)

- [spring-projects/spring-petclinic](https://github.com/spring-projects/spring-petclinic) — modern Spring Boot, annotations
- [spring-petclinic/spring-framework-petclinic](https://github.com/spring-petclinic/spring-framework-petclinic) — plain Spring Framework with XML config (`src/main/resources/spring/*.xml`)
- `fixtures/haunted-house` — a small synthetic app we write ourselves with known ground-truth edges
  (Lombok, parent beans, `getBean` by name, a reflection call, a string-keyed handler registry)

## Pre-existing code and dependencies

**Pre-existing code: none.** Everything in this repository was written from scratch during the submission period.
Third-party libraries are used only as declared dependencies, never copied in. Their licences are listed below.

| Where | Dependency | Why |
|---|---|---|
| all Java modules (test) | JUnit 5 (`junit-jupiter`, EPL-2.0), jqwik (EPL-2.0) | example and property-based tests |
| `ghostmap-core` | tree-sitter-ng + tree-sitter-java (MIT), ASM (BSD-3-Clause) | L1 Java parsing with bundled natives; L2 class/JAR reading without class loading |
| `ghostmap-core` (test) | Lombok (MIT), Spring annotations (Apache-2.0), Jakarta Inject/Annotations (Apache-2.0) | compile self-contained generated-member and annotation-wiring bytecode samples |
| `ghostmap-cli` | picocli (Apache-2.0) | validated commands, usage help, and process exit codes |
| `ghostmap-probe` | Byte Buddy 1.18.17 (Apache-2.0) | real JVM method instrumentation, shaded into the Java agent jar |
| `ghostmap-mcp` | official MCP Java SDK (MIT) | JSON schemas, tool handling, and newline-delimited stdio transport |
| `fixtures/haunted-house` | Spring Framework (Apache-2.0), Lombok (MIT) | synthetic wiring, proxy, JDBC, and generated-member target |
| `fixtures/haunted-house` (test) | Spring Test (Apache-2.0), H2 (MPL-2.0/EPL-1.0), Jackson (Apache-2.0), JUnit 5 (EPL-2.0) | executable fixture and ground-truth validation |
| `ghostmap-model` | Jackson 3 (Apache-2.0), `networknt/json-schema-validator` (Apache-2.0) | deterministic snapshot & card JSON serialisation and draft 2020-12 card schema validation |
| `web/` | React, React DOM (MIT), Cytoscape.js (MIT) | séance room UI and interactive graph |
| `web/` (build & test) | Vite, `@vitejs/plugin-react` (MIT), TypeScript (Apache-2.0), `@types/react*` (MIT), `@types/cytoscape` (MIT), Vitest (MIT), fast-check (MIT) | static GitHub Pages build and view-model property tests |

L1 uses the permitted `bonede/tree-sitter-ng` fallback behind `SourceLayer`. The official jtreesitter artifact
requires separately installed native tree-sitter and Java grammar libraries; it does not provide a self-contained
Maven/CI runtime. tree-sitter-ng packages those native libraries for the supported CI platforms, avoiding an
undeclared system installation.

The fixed-order join runs with `new JoinPolicy().join(sourceFacts, bytecodeFacts, wiringFacts, runtimeFacts)` across
rules `R01`–`R10` (wiring and runtime inputs are optional). `index` supports `--src`, `--classes`, `--resources`,
`--spring-profile`, `--runtime`, and `--ast-only`, writing git-repo-relative `loc.file` paths and `ghostmap.snapshot/v1`
JSON. `WiringLayer` uses secure JDK StAX plus direct ASM metadata reads—it never loads target classes, boots Spring, or
fetches external XML resources.

## Build

Requires JDK 25 and Node 22+.

```
./mvnw -B verify                                     # analysis engine modules
./mvnw -B -f fixtures/haunted-house/pom.xml verify  # standalone synthetic fixture
cd web && npm ci && npm run build
```

CI (`.github/workflows/ci.yml`) runs all three.

## Index CLI

Build/install the reactor artifacts once, then run the configured picocli main class:

```bash
./mvnw -q -pl ghostmap-cli -am install -DskipTests
./mvnw -q -f ghostmap-cli/pom.xml exec:java \
  -Dexec.args="index --src fixtures/haunted-house/src/main/java --classes fixtures/haunted-house/target/classes --out snapshots/haunted-house-static.ghostmap.json"
```

Omit `--classes` for an AST-only snapshot. `--classes` accepts comma-separated class directories or JARs. Pass `--runtime path/to/runtime-edges.jsonl` to join a probe trace with the R06 runtime floor and R08 phantom rules. The first spring-framework-petclinic checkpoint is in [`bench/blind-spot-spring-framework-petclinic.md`](bench/blind-spot-spring-framework-petclinic.md); that snapshot joined AST, BYTECODE, and RUNTIME only, and does not include the Spring wiring layer.
`scripts/regen-snapshot.sh` wraps the same command and explicitly skips the not-yet-implemented benchmark/diff steps.

## Runtime probe Java agent

Build the shaded Java 17 agent and attach it to a separate target JVM:

```bash
./mvnw -q -pl ghostmap-probe -am package
java -javaagent:ghostmap-probe/target/ghostmap-probe-agent.jar=include=com.example.app,exclude=com.example.app.generated,out=runtime-edges.jsonl,edgeLimit=100000,trigger=ghostmap.dump,log=ghostmap-probe.log \
  -jar target-app.jar
```

Package lists in `include` and `exclude` use semicolons when more than one prefix is needed. Optional settings are
`out` (default `runtime-edges.jsonl`), `edgeLimit` (default 100000), `trigger`, `triggerPollMillis` (default 250),
`log` (default `ghostmap-probe.log`), and `runId` (default random UUID). Creating the configured trigger file appends
a dump and consumes the file; JVM shutdown appends a final dump. Probe diagnostics go only to the configured log.

Each JSONL line is one complete `ghostmap.runtime/v1` aggregate with `runId`, `startedAt`, `endedAt`, dump reason,
include/exclude filters, edge limit, dropped-event count, and sorted caller→callee pairs. Each method identity contains
only binary owner, method name, and JVM descriptor; each pair contains hits and a conservative dispatch kind. The
probe never records arguments, return values, or request data. Advice obtains callers from a thread-local shadow
stack; `StackWalker` is used only if an instrumented entry has no shadow-stack caller. Byte Buddy is relocated inside
the agent jar and is not required by the target application. Classes loaded by a child loader that delegates to the
application/system loader are supported; a fully isolated parent-null loader cannot currently reach the probe runtime.

Run both pinned public Petclinic test suites with the agent explicitly, outside default CI:

```bash
JAVA_HOME=/home/box/.local/jvm/temurin-25 bench/run-workloads.sh
```

The script verifies the pinned commits, builds the agent, passes it to each Maven Surefire fork with `-javaagent`,
validates and summarizes the resulting JSONL, and keeps all raw output under gitignored `bench/out/`. See
[`bench/workloads.md`](bench/workloads.md) for the recorded Task 13 commands, counts, and coverage limits.

## MCP server

Build the runnable shaded jar, then start the read-only stdio server with any snapshot:

```bash
./mvnw -q -pl ghostmap-mcp -am package -DskipTests
java -jar ghostmap-mcp/target/ghostmap-mcp-all.jar \
  --snapshot snapshots/haunted-house.ghostmap.json
```

The server exposes all 11 read-only tools from `design.md` over newline-delimited JSON-RPC stdio (and is registered in
[`.kiro/settings/mcp.json`](.kiro/settings/mcp.json)): `ghostmap_status`, `find_symbol`, `get_callees`, `get_callers`,
`get_edge_evidence`, `list_entrypoints`, `get_transaction_card`, `list_unresolved`, `blind_spot_report`, `explain_path`,
and `who_injects`. Results include `snapshotId`, `codeVersion`, provenance, confidence, rule IDs, and per-layer
evidence, with `maxResults` / `--max-bytes` truncation and structured errors (`NOT_FOUND`, `AMBIGUOUS`,
`STALE_SNAPSHOT`, `TOO_LARGE`, `INVALID_ARGUMENT`). Run `node scripts/demo-mcp-session.mjs` for a live end-to-end stdio
walkthrough.

## Repository layout

See [`.kiro/steering/structure.md`](.kiro/steering/structure.md). Specs live in
[`.kiro/specs/ghost-map-core/`](.kiro/specs/ghost-map-core/).

## Built with Kiro

See [`docs/kiro-usage.md`](docs/kiro-usage.md) for how specs, steering, hooks, MCP and property-based testing
were used.

## License

Apache-2.0. See [LICENSE](LICENSE).
