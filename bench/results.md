# Ghost Map Benchmark Results (AST-only vs Ghost Map)

Reproducible benchmark comparing Ghost Map's **AST-only** baseline (L1 tree-sitter source parsing with best-effort receiver typing) against **Ghost Map** (4-layer join: L1 Source + L2 Bytecode + L3 Spring Wiring + L4 Runtime Probe).

## Reproducibility & Inputs

- **Generated at**: `2026-11-29T13:40:21Z`
- **Ghost Map commit**: `f02a005e9eecc8f2d40e1757330720f92934eb0e`
- **JDK**: `openjdk version 25.0.5.1 2026-11-17 LTS`
- **Single command**: `./bench/run.sh` (on Windows: Git Bash `bench/run.sh` with JDK 25 and ASCII `TEMP`/`TMP`)
- **Targets**:
  - **Ground Truth A**: `fixtures/haunted-house` (`fixtures/haunted-house/ground-truth.json`, 12 hand-labelled edges across 9 causes)
  - **Ground Truth B (spring-petclinic)**: `https://github.com/spring-projects/spring-petclinic.git` @ `500158f732419217507c7656904b8e6aa1bcc0d6`
  - **Ground Truth B (spring-framework-petclinic)**: `https://github.com/spring-petclinic/spring-framework-petclinic.git` @ `d980667952cdfd9c69e87cce2efadc89938af6f0`, `--spring-profile jdbc`

## Ground Truth A — `fixtures/haunted-house` (Hand-Labelled Edges)

Ghost Map is evaluated both **statically (L1+L2+L3, before any runtime trace)** and with **all 4 layers (L1+L2+L3+L4)**. Dynamic-dispatch edges that cannot be statically resolved (`getBean(var)`, `Method.invoke`, variable `Map.get`) are counted under **Flagged Unresolved / Phantom** rather than silently missed.

| Approach | Predicted | Flagged Unresolved / Phantom | Silent Misses | Handled (Predicted + Flagged) / Total |
|---|---:|---:|---:|---:|
| AST-only (L1) | 0 | 0 | 12 | 0/12 (0.00%) |
| Ghost Map static (L1+L2+L3) | 10 | 2 | 0 | 12/12 (100.00%) |
| Ghost Map 4-layer (L1+L2+L3+L4) | 10 | 2 | 0 | 12/12 (100.00%) |

### Ground Truth A — Breakdown by Cause

| Edge Label | Cause | AST-only (L1) | Ghost Map Static (L1–L3) | Ghost Map 4-Layer (L1–L4) |
|---|---|---|---|---|
| `lombok-required-constructor` | `LOMBOK` | MISSED (generated constructor or bean injection missing) | PREDICTED (generated ctor node + 2 constructor INJECTS edges) | PREDICTED (generated ctor node + 2 constructor INJECTS edges) |
| `lombok-data-setter` | `LOMBOK` | MISSED (not present in snapshot) | PREDICTED (CANDIDATE (AST+BYTECODE, conf=0.93)) | PREDICTED (CONFIRMED (AST+BYTECODE+RUNTIME, conf=1.00)) |
| `qualifier-selects-whispering-implementation` | `QUALIFIED_INTERFACE_DISPATCH` | MISSED (not present in snapshot) | PREDICTED (PREDICTED (AST+BYTECODE+WIRING, conf=0.95)) | PREDICTED (CONFIRMED (AST+BYTECODE+WIRING+RUNTIME, conf=1.00)) |
| `xml-parent-inherits-class` | `XML_PARENT` | MISSED (not present in snapshot) | PREDICTED (PREDICTED (WIRING, conf=0.80)) | PREDICTED (PREDICTED (WIRING, conf=0.80)) |
| `xml-parent-inherits-announcer-reference` | `XML_PARENT` | MISSED (not present in snapshot) | PREDICTED (PREDICTED (WIRING, conf=0.80)) | PREDICTED (PREDICTED (WIRING, conf=0.80)) |
| `constant-name-getbean-resolves-child` | `CONSTANT_GETBEAN` | MISSED (not present in snapshot) | PREDICTED (PREDICTED (AST+BYTECODE+WIRING, conf=0.99)) | PREDICTED (PREDICTED (AST+BYTECODE+WIRING, conf=0.99)) |
| `variable-name-getbean-remains-unresolved` | `VARIABLE_GETBEAN` | MISSED (not flagged as UNRESOLVED) | UNRESOLVED_FLAGGED (flagged UNRESOLVED (DYNAMIC)) | UNRESOLVED_FLAGGED (flagged UNRESOLVED (DYNAMIC)) |
| `method-invoke-reaches-whispering-implementation` | `REFLECTION` | MISSED (not present in snapshot) | UNRESOLVED_FLAGGED (flagged UNRESOLVED (REFLECTION)) | UNRESOLVED_FLAGGED (UNRESOLVED site + linked PHANTOM runtime edge) |
| `registry-key-selects-rattling-handler` | `REGISTRY` | MISSED (not present in snapshot) | PREDICTED (CANDIDATE (AST+BYTECODE, conf=0.74)) | PREDICTED (CONFIRMED (AST+BYTECODE+RUNTIME, conf=1.00)) |
| `tour-enters-service-through-transactional-proxy` | `TRANSACTIONAL_PROXY` | MISSED (not present in snapshot) | PREDICTED (PREDICTED (AST+BYTECODE+WIRING, conf=0.99)) | PREDICTED (CONFIRMED (AST+BYTECODE+WIRING+RUNTIME, conf=1.00)) |
| `jdbc-template-update-call` | `JDBC` | MISSED (not present in snapshot) | PREDICTED (PREDICTED (AST+BYTECODE+WIRING, conf=0.99)) | PREDICTED (PREDICTED (AST+BYTECODE+WIRING, conf=0.99)) |
| `jdbc-write-touches-spirits-table` | `JDBC` | MISSED (not present in snapshot) | PREDICTED (PREDICTED (BYTECODE, conf=0.90)) | PREDICTED (PREDICTED (BYTECODE, conf=0.90)) |

## Ground Truth B — Pinned Petclinic Runtime-Observed Edges (Exercised Code Only)

Each target's Maven test suite was executed under `ghostmap-probe-agent.jar` (`include=org.springframework.samples`). Because `src/main/java` and `target/classes` are indexed symmetrically for both AST-only and Ghost Map, we report **both**:

1. **Main-source exercised pairs**: runtime pairs where both caller and callee belong to application classes (`src/main/java`), excluding JUnit `*Test` callers.
2. **All recorded runtime pairs**: exact snapshot blind-spot totals including test-to-application calls (which appear as phantoms when `test-classes` is excluded).

| Target (Commit) | Layers | Main-Scope Exercised Pairs | AST-only Recall (Main) | Ghost Map Static Recall (Main) | All Runtime Pairs | AST-only Recall (All) | Ghost Map Static Recall (All) | Unresolved Sites | Phantom Edges (All) |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| `spring-petclinic` (`500158f`) | `AST+BYTECODE+WIRING+RUNTIME` | 290 | 37/290 (12.76%) | 40/290 (13.79%) | 746 | 37/746 (4.96%) | 40/746 (5.36%) | 0 | 706 |
| `spring-framework-petclinic` (`d980667`) | `AST+BYTECODE+WIRING+RUNTIME` | 136 | 66/136 (48.53%) | 69/136 (50.74%) | 417 | 66/417 (15.83%) | 69/417 (16.55%) | 13 | 348 |

### `spring-petclinic` details

- **Commit**: `500158f732419217507c7656904b8e6aa1bcc0d6`
- **AST-only snapshot**: `sha256:9b3c4cdca6e370fb3405b0a05f8c265704c66aaf34c007a9f2fcee458d2d84ee` (145 nodes, 64 edges)
- **Ghost Map 4-layer snapshot**: `sha256:ed662da9bfd869a4e50f5b43665554196ddcf6985499471bb3af6eb3d36b144a` (446 nodes, 1108 edges)
- **Exercised method share**: 177 / 307 (57.65%)
- **Main-scope edges recovered by Ghost Map beyond AST-only**: 3 ({"BYTECODE_EXACT": 1, "GENERATED_OR_BRIDGE": 2})
- **Unresolved sites**: `{"GETBEAN": 0, "OTHER": 0, "PROXY": 0, "REFLECTION": 0, "REGISTRY": 0}`

### `spring-framework-petclinic` details

- **Commit**: `d980667952cdfd9c69e87cce2efadc89938af6f0` · **Spring profile**: `jdbc`
- **AST-only snapshot**: `sha256:09f3aa9a413ad59922b1e8c7a30dc2b5cd57e3182d2d9407d36f116a3eaa5e20` (263 nodes, 84 edges)
- **Ghost Map 4-layer snapshot**: `sha256:d90d6c9269254d19d22cd931c8be2ae8c8d1754ef214cabb53ed12d80e78abea` (617 nodes, 977 edges)
- **Exercised method share**: 172 / 383 (44.91%)
- **Main-scope edges recovered by Ghost Map beyond AST-only**: 3 ({"BYTECODE_EXACT": 3})
- **Unresolved sites**: `{"GETBEAN": 0, "OTHER": 13, "PROXY": 0, "REFLECTION": 0, "REGISTRY": 0}`

## Honest Scope & Caveats

- **Exercised code only**: Recall on Ground Truth B is measured strictly over pairs executed by each project's test suite and **must not** be extrapolated to un-exercised code.
- **Workload**: Both Petclinic runtime traces come from running their Maven test suites under `ghostmap-probe-agent.jar`, not live HTTP load tests.
- **Baseline naming**: The AST-only baseline is Ghost Map's own L1 tree-sitter source layer (`--ast-only`), not a third-party product.
- **Phantoms in all-pairs count**: Runtime pairs whose caller is a JUnit `*Test` class (outside `src/main/java` / `target/classes`) are counted as `PHANTOM` in the all-pairs column; the main-scope column isolates application-to-application calls. (For comparison, the Task 14 checkpoint in `bench/blind-spot-spring-framework-petclinic.md` passed `target/test-classes` to L2 and reported 149/417 = 35.73% on all pairs; here L1 and L2 share the symmetric `src/main/java` / `target/classes` scope.)
- **Framework-driven runtime phantoms**: In `spring-petclinic`, many main-scope runtime phantoms arise from Hibernate/Thymeleaf/Spring MVC invoking entity getters/setters and repository proxies across framework frames, which have no direct static Java call edge in `src/main/java`. Surfacing those gaps as `PHANTOM` edges is Ghost Map's blind-spot measurement working as designed.
