#!/usr/bin/env python3
"""Evaluate AST-only vs Ghost Map snapshots on Ground Truth A (haunted-house) and B (Petclinics)."""
from __future__ import annotations

import argparse
import json
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path
from typing import Any


def load_json(path: Path) -> dict[str, Any]:
    return json.loads(path.read_text(encoding="utf-8"))


def normalize_id(raw: str | None) -> str | None:
    return raw if raw else None


def match_ground_truth_edge(gt_edge: dict[str, Any], snapshot: dict[str, Any]) -> tuple[str, str]:
    """Return (outcome, detail) in {'PREDICTED', 'UNRESOLVED_FLAGGED', 'PHANTOM_OBSERVED', 'MISSED'}."""
    gt_kind = gt_edge["kind"]
    gt_from = gt_edge["from"]
    gt_to = normalize_id(gt_edge.get("to"))
    gt_site = normalize_id(gt_edge.get("site"))
    edges = snapshot.get("edges", [])
    nodes_by_id = {n["id"]: n for n in snapshot.get("nodes", [])}

    # Special case: GT itself expects an UNRESOLVED dynamic site
    if gt_kind == "UNRESOLVED":
        for edge in edges:
            if edge.get("kind") == "UNRESOLVED" and (
                edge.get("from") == gt_from
                or edge.get("site") == gt_site
                or (gt_from and str(edge.get("from", "")).startswith(gt_from.rsplit("@", 1)[0] + "@"))
            ):
                return "UNRESOLVED_FLAGGED", f"flagged UNRESOLVED ({edge.get('dispatch')})"
        return "MISSED", "not flagged as UNRESOLVED"

    # Special case: Lombok required constructor INJECTS bean -> generated <init>
    if gt_edge["label"] == "lombok-required-constructor":
        # Check either direct INJECTS/CALLS edge or that the generated constructor node exists in bytecode + bean exists
        for edge in edges:
            if edge.get("from") == gt_from and edge.get("to") == gt_to:
                return "PREDICTED", f"{edge.get('kind')} ({'+'.join(edge.get('provenance', []))})"
        ctor_node = nodes_by_id.get(gt_to)
        bean_node = nodes_by_id.get(gt_from)
        if ctor_node and bean_node and ctor_node.get("attrs", {}).get("generated") is True:
            # Also check if any INJECTS edge targets the bean's dependencies (constructor injection wired)
            bean_injects = [e for e in edges if e.get("kind") == "INJECTS" and e.get("from") == gt_from]
            if bean_injects:
                return "PREDICTED", f"generated ctor node + {len(bean_injects)} constructor INJECTS edges"
        return "MISSED", "generated constructor or bean injection missing"

    # Exact resolved edge match (static or confirmed)
    for edge in edges:
        if edge.get("kind") == gt_kind and edge.get("from") == gt_from and edge.get("to") == gt_to:
            status = edge.get("status", "")
            prov = "+".join(edge.get("provenance", []))
            if status == "PHANTOM":
                return "PHANTOM_OBSERVED", f"PHANTOM ({prov})"
            return "PREDICTED", f"{status} ({prov}, conf={edge.get('confidence'):.2f})"

    # For CALLS that resolved to a target via PHANTOM runtime edge (same from -> to)
    if gt_kind == "CALLS":
        for edge in edges:
            if edge.get("kind") == "PHANTOM" and edge.get("from") == gt_from and edge.get("to") == gt_to:
                # Check whether there is ALSO an explicit UNRESOLVED site in the same caller
                has_unresolved = any(
                    u.get("kind") == "UNRESOLVED"
                    and (
                        u.get("site") == gt_site
                        or str(u.get("from", "")).startswith(f"s:{gt_from}@")
                    )
                    for u in edges
                )
                if has_unresolved:
                    return "UNRESOLVED_FLAGGED", "UNRESOLVED site + linked PHANTOM runtime edge"
                return "PHANTOM_OBSERVED", "PHANTOM runtime edge only"

        # Constant getBean: GT target is bean id (b:...), Ghost Map R07 may emit CALLS from caller or site -> bean
        for edge in edges:
            if edge.get("to") == gt_to and (
                edge.get("from") == gt_from
                or (gt_site and edge.get("site") == gt_site)
                or str(edge.get("from", "")).startswith(f"s:{gt_from}@")
            ):
                prov = "+".join(edge.get("provenance", []))
                return "PREDICTED", f"{edge.get('status')} ({prov}, conf={edge.get('confidence'):.2f})"

        # Dynamic sites (reflection / registry) flagged honestly as UNRESOLVED without runtime
        if gt_site:
            for edge in edges:
                if edge.get("kind") == "UNRESOLVED" and (
                    edge.get("site") == gt_site
                    or edge.get("from") == gt_site
                    or str(edge.get("from", "")).startswith(f"s:{gt_from}@")
                ):
                    return "UNRESOLVED_FLAGGED", f"flagged UNRESOLVED ({edge.get('dispatch')})"

    return "MISSED", "not present in snapshot"


def evaluate_ground_truth_a(
    gt: dict[str, Any],
    ast_snap: dict[str, Any],
    gm_static_snap: dict[str, Any],
    gm_full_snap: dict[str, Any],
) -> dict[str, Any]:
    rows = []
    by_cause: dict[str, dict[str, int]] = defaultdict(
        lambda: {
            "total": 0,
            "ast_predicted": 0,
            "ast_unresolved": 0,
            "ast_missed": 0,
            "gm_static_predicted": 0,
            "gm_static_unresolved": 0,
            "gm_static_missed": 0,
            "gm_full_predicted": 0,
            "gm_full_unresolved": 0,
            "gm_full_missed": 0,
        }
    )

    for gt_edge in gt["edges"]:
        cause = gt_edge["cause"]
        ast_out, ast_detail = match_ground_truth_edge(gt_edge, ast_snap)
        gms_out, gms_detail = match_ground_truth_edge(gt_edge, gm_static_snap)
        gmf_out, gmf_detail = match_ground_truth_edge(gt_edge, gm_full_snap)

        rows.append(
            {
                "label": gt_edge["label"],
                "cause": cause,
                "kind": gt_edge["kind"],
                "ast": ast_out,
                "astDetail": ast_detail,
                "gmStatic": gms_out,
                "gmStaticDetail": gms_detail,
                "gmFull": gmf_out,
                "gmFullDetail": gmf_detail,
            }
        )

        bucket = by_cause[cause]
        bucket["total"] += 1
        for prefix, outcome in (("ast", ast_out), ("gm_static", gms_out), ("gm_full", gmf_out)):
            if outcome == "PREDICTED":
                bucket[f"{prefix}_predicted"] += 1
            elif outcome in ("UNRESOLVED_FLAGGED", "PHANTOM_OBSERVED"):
                bucket[f"{prefix}_unresolved"] += 1
            else:
                bucket[f"{prefix}_missed"] += 1

    totals = {
        "total": len(rows),
        "astPredicted": sum(1 for r in rows if r["ast"] == "PREDICTED"),
        "astFlagged": sum(1 for r in rows if r["ast"] in ("UNRESOLVED_FLAGGED", "PHANTOM_OBSERVED")),
        "astMissed": sum(1 for r in rows if r["ast"] == "MISSED"),
        "gmStaticPredicted": sum(1 for r in rows if r["gmStatic"] == "PREDICTED"),
        "gmStaticFlagged": sum(1 for r in rows if r["gmStatic"] in ("UNRESOLVED_FLAGGED", "PHANTOM_OBSERVED")),
        "gmStaticMissed": sum(1 for r in rows if r["gmStatic"] == "MISSED"),
        "gmFullPredicted": sum(1 for r in rows if r["gmFull"] == "PREDICTED"),
        "gmFullFlagged": sum(1 for r in rows if r["gmFull"] in ("UNRESOLVED_FLAGGED", "PHANTOM_OBSERVED")),
        "gmFullMissed": sum(1 for r in rows if r["gmFull"] == "MISSED"),
    }
    return {"totals": totals, "byCause": dict(by_cause), "rows": rows}


def is_test_method(method_id: str) -> bool:
    owner = method_id.removeprefix("m:").split("#", 1)[0]
    simple = owner.rsplit(".", 1)[-1]
    return simple.endswith("Test") or simple.endswith("Tests") or simple.endswith("IT")


def evaluate_ground_truth_b(
    name: str,
    commit: str,
    repo: str,
    profile: str | None,
    ast_snap: dict[str, Any],
    gm_snap: dict[str, Any],
) -> dict[str, Any]:
    gm_edges = gm_snap.get("edges", [])
    ast_edges = ast_snap.get("edges", [])
    report = gm_snap.get("report", {})

    runtime_edges = [e for e in gm_edges if "RUNTIME" in e.get("provenance", [])]
    confirmed_all = [e for e in runtime_edges if e.get("status") == "CONFIRMED"]
    phantom_all = [e for e in runtime_edges if e.get("status") == "PHANTOM"]
    ast_on_runtime_all = [e for e in runtime_edges if "AST" in e.get("provenance", [])]

    # Fair main-source scope: runtime pairs where both caller and callee belong to src/main/java (non-test classes)
    main_runtime = [
        e
        for e in runtime_edges
        if not is_test_method(e.get("from", "")) and not is_test_method(e.get("to") or "")
    ]
    main_confirmed = [e for e in main_runtime if e.get("status") == "CONFIRMED"]
    main_phantom = [e for e in main_runtime if e.get("status") == "PHANTOM"]
    main_ast = [e for e in main_runtime if "AST" in e.get("provenance", [])]

    # Cause breakdown for Ghost Map static predictions that AST-only missed (among main-scope runtime pairs)
    gm_only_main = [e for e in main_confirmed if "AST" not in e.get("provenance", [])]
    nodes_by_id = {n["id"]: n for n in gm_snap.get("nodes", [])}
    recovered_by_cause: dict[str, int] = defaultdict(int)
    for e in gm_only_main:
        from_gen = bool(nodes_by_id.get(e["from"], {}).get("attrs", {}).get("generated"))
        to_gen = bool(nodes_by_id.get(e.get("to") or "", {}).get("attrs", {}).get("generated"))
        if "WIRING" in e.get("provenance", []):
            recovered_by_cause["SPRING_WIRING"] += 1
        elif from_gen or to_gen:
            recovered_by_cause["GENERATED_OR_BRIDGE"] += 1
        elif e.get("dispatch") in ("INTERFACE", "VIRTUAL"):
            recovered_by_cause["VIRTUAL_OR_INTERFACE_DISPATCH"] += 1
        else:
            recovered_by_cause["BYTECODE_EXACT"] += 1

    return {
        "name": name,
        "repo": repo,
        "commit": commit,
        "profile": profile,
        "astSnapshotId": ast_snap.get("snapshotId"),
        "gmSnapshotId": gm_snap.get("snapshotId"),
        "astNodeCount": len(ast_snap.get("nodes", [])),
        "astEdgeCount": len(ast_edges),
        "gmNodeCount": len(gm_snap.get("nodes", [])),
        "gmEdgeCount": len(gm_edges),
        "layersRun": gm_snap.get("layersRun", []),
        "runtimePairsAll": len(runtime_edges),
        "astPredictedAll": len(ast_on_runtime_all),
        "gmPredictedAll": len(confirmed_all),
        "phantomsAll": len(phantom_all),
        "astRecallAll": (len(ast_on_runtime_all) / len(runtime_edges)) if runtime_edges else None,
        "gmRecallAll": (len(confirmed_all) / len(runtime_edges)) if runtime_edges else None,
        "runtimePairsMain": len(main_runtime),
        "astPredictedMain": len(main_ast),
        "gmPredictedMain": len(main_confirmed),
        "phantomsMain": len(main_phantom),
        "astRecallMain": (len(main_ast) / len(main_runtime)) if main_runtime else None,
        "gmRecallMain": (len(main_confirmed) / len(main_runtime)) if main_runtime else None,
        "recoveredMainByCause": dict(recovered_by_cause),
        "unresolvedSites": report.get("unresolvedSites", {}),
        "unresolvedTotal": sum(report.get("unresolvedSites", {}).values()),
        "exercised": report.get("exercised", {}),
        "caveat": report.get("caveat", ""),
    }


def fmt_pct(value: float | None) -> str:
    if value is None:
        return "n/a"
    return f"{value * 100:.2f}%"


def render_markdown(
    generated_at: str,
    ghostmap_commit: str,
    java_version: str,
    gt_a: dict[str, Any],
    gt_b_list: list[dict[str, Any]],
) -> str:
    lines: list[str] = []
    lines.append("# Ghost Map Benchmark Results (AST-only vs Ghost Map)")
    lines.append("")
    lines.append(
        "Reproducible benchmark comparing Ghost Map's **AST-only** baseline (L1 tree-sitter source parsing "
        "with best-effort receiver typing) against **Ghost Map** (4-layer join: L1 Source + L2 Bytecode + "
        "L3 Spring Wiring + L4 Runtime Probe)."
    )
    lines.append("")
    lines.append("## Reproducibility & Inputs")
    lines.append("")
    lines.append(f"- **Generated at**: `{generated_at}`")
    lines.append(f"- **Ghost Map commit**: `{ghostmap_commit}`")
    lines.append(f"- **JDK**: `{java_version}`")
    lines.append("- **Single command**: `./bench/run.sh` (on Windows: Git Bash `bench/run.sh` with JDK 25 and ASCII `TEMP`/`TMP`)")
    lines.append("- **Targets**:")
    lines.append("  - **Ground Truth A**: `fixtures/haunted-house` (`fixtures/haunted-house/ground-truth.json`, 12 hand-labelled edges across 9 causes)")
    for b in gt_b_list:
        prof = f", `--spring-profile {b['profile']}`" if b["profile"] else ""
        lines.append(f"  - **Ground Truth B ({b['name']})**: `{b['repo']}` @ `{b['commit']}`{prof}")
    lines.append("")

    # Ground Truth A
    t = gt_a["totals"]
    lines.append("## Ground Truth A — `fixtures/haunted-house` (Hand-Labelled Edges)")
    lines.append("")
    lines.append(
        "Ghost Map is evaluated both **statically (L1+L2+L3, before any runtime trace)** and with **all 4 layers "
        "(L1+L2+L3+L4)**. Dynamic-dispatch edges that cannot be statically resolved (`getBean(var)`, `Method.invoke`, "
        "variable `Map.get`) are counted under **Flagged Unresolved / Phantom** rather than silently missed."
    )
    lines.append("")
    lines.append("| Approach | Predicted | Flagged Unresolved / Phantom | Silent Misses | Handled (Predicted + Flagged) / Total |")
    lines.append("|---|---:|---:|---:|---:|")
    lines.append(
        f"| AST-only (L1) | {t['astPredicted']} | {t['astFlagged']} | {t['astMissed']} | "
        f"{t['astPredicted'] + t['astFlagged']}/{t['total']} ({fmt_pct((t['astPredicted'] + t['astFlagged']) / t['total'])}) |"
    )
    lines.append(
        f"| Ghost Map static (L1+L2+L3) | {t['gmStaticPredicted']} | {t['gmStaticFlagged']} | {t['gmStaticMissed']} | "
        f"{t['gmStaticPredicted'] + t['gmStaticFlagged']}/{t['total']} ({fmt_pct((t['gmStaticPredicted'] + t['gmStaticFlagged']) / t['total'])}) |"
    )
    lines.append(
        f"| Ghost Map 4-layer (L1+L2+L3+L4) | {t['gmFullPredicted']} | {t['gmFullFlagged']} | {t['gmFullMissed']} | "
        f"{t['gmFullPredicted'] + t['gmFullFlagged']}/{t['total']} ({fmt_pct((t['gmFullPredicted'] + t['gmFullFlagged']) / t['total'])}) |"
    )
    lines.append("")

    lines.append("### Ground Truth A — Breakdown by Cause")
    lines.append("")
    lines.append("| Edge Label | Cause | AST-only (L1) | Ghost Map Static (L1–L3) | Ghost Map 4-Layer (L1–L4) |")
    lines.append("|---|---|---|---|---|")
    for row in gt_a["rows"]:
        lines.append(
            f"| `{row['label']}` | `{row['cause']}` | {row['ast']} ({row['astDetail']}) | "
            f"{row['gmStatic']} ({row['gmStaticDetail']}) | {row['gmFull']} ({row['gmFullDetail']}) |"
        )
    lines.append("")

    # Ground Truth B
    lines.append("## Ground Truth B — Pinned Petclinic Runtime-Observed Edges (Exercised Code Only)")
    lines.append("")
    lines.append(
        "Each target's Maven test suite was executed under `ghostmap-probe-agent.jar` (`include=org.springframework.samples`). "
        "Because `src/main/java` and `target/classes` are indexed symmetrically for both AST-only and Ghost Map, we report **both**:"
    )
    lines.append("")
    lines.append("1. **Main-source exercised pairs**: runtime pairs where both caller and callee belong to application classes (`src/main/java`), excluding JUnit `*Test` callers.")
    lines.append("2. **All recorded runtime pairs**: exact snapshot blind-spot totals including test-to-application calls (which appear as phantoms when `test-classes` is excluded).")
    lines.append("")
    lines.append(
        "| Target (Commit) | Layers | Main-Scope Exercised Pairs | AST-only Recall (Main) | Ghost Map Static Recall (Main) | "
        "All Runtime Pairs | AST-only Recall (All) | Ghost Map Static Recall (All) | Unresolved Sites | Phantom Edges (All) |"
    )
    lines.append("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    for b in gt_b_list:
        lines.append(
            f"| `{b['name']}` (`{b['commit'][:7]}`) | `{'+'.join(b['layersRun'])}` | "
            f"{b['runtimePairsMain']} | {b['astPredictedMain']}/{b['runtimePairsMain']} ({fmt_pct(b['astRecallMain'])}) | "
            f"{b['gmPredictedMain']}/{b['runtimePairsMain']} ({fmt_pct(b['gmRecallMain'])}) | "
            f"{b['runtimePairsAll']} | {b['astPredictedAll']}/{b['runtimePairsAll']} ({fmt_pct(b['astRecallAll'])}) | "
            f"{b['gmPredictedAll']}/{b['runtimePairsAll']} ({fmt_pct(b['gmRecallAll'])}) | "
            f"{b['unresolvedTotal']} | {b['phantomsAll']} |"
        )
    lines.append("")

    for b in gt_b_list:
        ex = b["exercised"]
        ex_m = ex.get("methodsExercised", 0)
        ex_s = ex.get("methodsInScope", 0)
        ex_share = fmt_pct(ex_m / ex_s) if ex_s else "n/a"
        lines.append(f"### `{b['name']}` details")
        lines.append("")
        lines.append(f"- **Commit**: `{b['commit']}`" + (f" · **Spring profile**: `{b['profile']}`" if b["profile"] else ""))
        lines.append(f"- **AST-only snapshot**: `{b['astSnapshotId']}` ({b['astNodeCount']} nodes, {b['astEdgeCount']} edges)")
        lines.append(f"- **Ghost Map 4-layer snapshot**: `{b['gmSnapshotId']}` ({b['gmNodeCount']} nodes, {b['gmEdgeCount']} edges)")
        lines.append(f"- **Exercised method share**: {ex_m} / {ex_s} ({ex_share})")
        lines.append(
            f"- **Main-scope edges recovered by Ghost Map beyond AST-only**: "
            f"{b['gmPredictedMain'] - b['astPredictedMain']} "
            f"({json.dumps(b['recoveredMainByCause'], sort_keys=True)})"
        )
        lines.append(f"- **Unresolved sites**: `{json.dumps(b['unresolvedSites'], sort_keys=True)}`")
        lines.append("")

    lines.append("## Honest Scope & Caveats")
    lines.append("")
    lines.append("- **Exercised code only**: Recall on Ground Truth B is measured strictly over pairs executed by each project's test suite and **must not** be extrapolated to un-exercised code.")
    lines.append("- **Workload**: Both Petclinic runtime traces come from running their Maven test suites under `ghostmap-probe-agent.jar`, not live HTTP load tests.")
    lines.append("- **Baseline naming**: The AST-only baseline is Ghost Map's own L1 tree-sitter source layer (`--ast-only`), not a third-party product.")
    lines.append("- **Phantoms in all-pairs count**: Runtime pairs whose caller is a JUnit `*Test` class (outside `src/main/java` / `target/classes`) are counted as `PHANTOM` in the all-pairs column; the main-scope column isolates application-to-application calls. (For comparison, the Task 14 checkpoint in `bench/blind-spot-spring-framework-petclinic.md` passed `target/test-classes` to L2 and reported 149/417 = 35.73% on all pairs; here L1 and L2 share the symmetric `src/main/java` / `target/classes` scope.)")
    lines.append("- **Framework-driven runtime phantoms**: In `spring-petclinic`, many main-scope runtime phantoms arise from Hibernate/Thymeleaf/Spring MVC invoking entity getters/setters and repository proxies across framework frames, which have no direct static Java call edge in `src/main/java`. Surfacing those gaps as `PHANTOM` edges is Ghost Map's blind-spot measurement working as designed.")
    lines.append("")
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--ground-truth", required=True)
    parser.add_argument("--hh-ast", required=True)
    parser.add_argument("--hh-static", required=True)
    parser.add_argument("--hh-full", required=True)
    parser.add_argument("--sp-ast", required=True)
    parser.add_argument("--sp-full", required=True)
    parser.add_argument("--sfp-ast", required=True)
    parser.add_argument("--sfp-full", required=True)
    parser.add_argument("--ghostmap-commit", required=True)
    parser.add_argument("--java-version", required=True)
    parser.add_argument("--out-md", required=True)
    parser.add_argument("--out-json", required=True)
    args = parser.parse_args()

    gt_a = evaluate_ground_truth_a(
        load_json(Path(args.ground_truth)),
        load_json(Path(args.hh_ast)),
        load_json(Path(args.hh_static)),
        load_json(Path(args.hh_full)),
    )
    gt_b = [
        evaluate_ground_truth_b(
            "spring-petclinic",
            "500158f732419217507c7656904b8e6aa1bcc0d6",
            "https://github.com/spring-projects/spring-petclinic.git",
            None,
            load_json(Path(args.sp_ast)),
            load_json(Path(args.sp_full)),
        ),
        evaluate_ground_truth_b(
            "spring-framework-petclinic",
            "d980667952cdfd9c69e87cce2efadc89938af6f0",
            "https://github.com/spring-petclinic/spring-framework-petclinic.git",
            "jdbc",
            load_json(Path(args.sfp_ast)),
            load_json(Path(args.sfp_full)),
        ),
    ]

    generated_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    payload = {
        "generatedAt": generated_at,
        "ghostmapCommit": args.ghostmap_commit,
        "javaVersion": args.java_version,
        "groundTruthA": gt_a,
        "groundTruthB": gt_b,
    }
    Path(args.out_json).parent.mkdir(parents=True, exist_ok=True)
    Path(args.out_json).write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    md = render_markdown(generated_at, args.ghostmap_commit, args.java_version, gt_a, gt_b)
    Path(args.out_md).write_text(md, encoding="utf-8")
    print(f"Wrote {args.out_md} and {args.out_json}")


if __name__ == "__main__":
    main()
