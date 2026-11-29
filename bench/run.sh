#!/usr/bin/env bash
# Reproducible single-command benchmark runner for Ghost Map (Requirement 10.1 & 10.2).
# Compares AST-only (L1) vs Ghost Map (L1..L4) on:
#   - Ground Truth A: fixtures/haunted-house/ground-truth.json
#   - Ground Truth B: pinned spring-petclinic and spring-framework-petclinic test workloads
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
out_dir="$root/bench/out/bench"
mkdir -p "$out_dir"

is_windows=false
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) is_windows=true ;;
esac

if [[ "$is_windows" == true ]]; then
  mvnw_bin="$root/mvnw.cmd"
  tmp_root="C:/Temp/ghostmap-bench"
  mkdir -p "$tmp_root"
  export TEMP="C:\\Temp"
  export TMP="C:\\Temp"
else
  mvnw_bin="$root/mvnw"
  tmp_root="$out_dir/runtime"
  mkdir -p "$tmp_root"
fi

python_bin="python3"
if ! command -v "$python_bin" >/dev/null 2>&1; then
  python_bin="python"
fi

if [[ -n "${JAVA_HOME:-}" ]]; then
  java_bin="$JAVA_HOME/bin/java"
else
  java_bin="$(command -v java)"
fi
java_version="$("$java_bin" -version 2>&1 | head -n 1 | tr -d '\r')"
ghostmap_commit="$(git -C "$root" rev-parse HEAD)"

echo "=== Ghost Map Benchmark Runner ==="
echo "Commit: $ghostmap_commit"
echo "Java:   $java_version"

echo "=== 1. Fetch pinned demo targets ==="
"$root/bench/fetch-targets.sh"

echo "=== 2. Build Ghost Map CLI and probe agent ==="
(cd "$root" && "$mvnw_bin" -q -B -pl ghostmap-cli,ghostmap-probe -am install -DskipTests)

agent_src="$root/ghostmap-probe/target/ghostmap-probe-agent.jar"
if [[ "$is_windows" == true ]]; then
  cp -f "$agent_src" "$tmp_root/ghostmap-probe-agent.jar"
  agent_path="C:\\Temp\\ghostmap-bench\\ghostmap-probe-agent.jar"
  extra_agent=""
  bba_jar="$(find "${USERPROFILE:-$HOME}/.m2/repository/net/bytebuddy/byte-buddy-agent" -name 'byte-buddy-agent-*.jar' ! -name '*-sources.jar' ! -name '*-javadoc.jar' 2>/dev/null | head -n 1 || true)"
  if [[ -n "$bba_jar" ]]; then
    cp -f "$bba_jar" "$tmp_root/byte-buddy-agent.jar"
    extra_agent="-javaagent:C:\\Temp\\ghostmap-bench\\byte-buddy-agent.jar -XX:+EnableDynamicAgentLoading "
  fi
else
  agent_path="$agent_src"
  extra_agent=""
fi

run_probe_workload() {
  local name="$1"
  local dir="$2"
  local include_pkg="$3"
  local exclude_pkg="$4"
  local runtime_out_posix="$tmp_root/$name-runtime.jsonl"
  local probe_log_posix="$tmp_root/$name-probe.log"
  rm -f "$runtime_out_posix" "$probe_log_posix"

  local runtime_out_jvm="$runtime_out_posix"
  local probe_log_jvm="$probe_log_posix"
  if [[ "$is_windows" == true ]]; then
    runtime_out_jvm="C:\\Temp\\ghostmap-bench\\$name-runtime.jsonl"
    probe_log_jvm="C:\\Temp\\ghostmap-bench\\$name-probe.log"
  fi

  local target_mvnw="$mvnw_bin"
  if [[ "$is_windows" == true && -f "$dir/mvnw.cmd" ]]; then
    target_mvnw="$dir/mvnw.cmd"
  elif [[ "$is_windows" == false && -x "$dir/mvnw" ]]; then
    target_mvnw="$dir/mvnw"
  fi

  local agent_opts="include=$include_pkg,out=$runtime_out_jvm,edgeLimit=250000,log=$probe_log_jvm,runId=$name-bench"
  if [[ -n "$exclude_pkg" ]]; then
    agent_opts="include=$include_pkg,exclude=$exclude_pkg,out=$runtime_out_jvm,edgeLimit=250000,log=$probe_log_jvm,runId=$name-bench"
  fi

  echo "=== Probing $name ==="
  (
    cd "$dir"
    "$target_mvnw" -q -B \
      -Dcheckstyle.skip=true \
      -Dspring-javaformat.skip=true \
      "-DargLine=${extra_agent}-javaagent:${agent_path}=${agent_opts}" \
      test
  )
  cp -f "$runtime_out_posix" "$out_dir/$name-runtime.jsonl"
}

run_cli_index() {
  local exec_args="$1"
  (cd "$root" && "$mvnw_bin" -q -B -f ghostmap-cli/pom.xml exec:java "-Dexec.args=$exec_args")
}

echo "=== 3. Ground Truth A: fixtures/haunted-house ==="
run_probe_workload "haunted-house" "$root/fixtures/haunted-house" "dev.ghostmap.fixtures.hauntedhouse" ""
run_cli_index "index --ast-only --src fixtures/haunted-house/src/main/java --out bench/out/bench/haunted-house-ast.ghostmap.json"
run_cli_index "index --src fixtures/haunted-house/src/main/java --classes fixtures/haunted-house/target/classes --resources fixtures/haunted-house/src/main/resources --out bench/out/bench/haunted-house-static.ghostmap.json"
run_cli_index "index --src fixtures/haunted-house/src/main/java --classes fixtures/haunted-house/target/classes --resources fixtures/haunted-house/src/main/resources --runtime bench/out/bench/haunted-house-runtime.jsonl --out bench/out/bench/haunted-house-full.ghostmap.json"

echo "=== 4. Ground Truth B1: spring-petclinic ==="
run_probe_workload "spring-petclinic" "$root/bench/targets/spring-petclinic" "org.springframework.samples" "org.springframework.samples.petclinic.generated"
run_cli_index "index --ast-only --src bench/targets/spring-petclinic/src/main/java --out bench/out/bench/spring-petclinic-ast.ghostmap.json"
run_cli_index "index --src bench/targets/spring-petclinic/src/main/java --classes bench/targets/spring-petclinic/target/classes --resources bench/targets/spring-petclinic/src/main/resources --runtime bench/out/bench/spring-petclinic-runtime.jsonl --out bench/out/bench/spring-petclinic-full.ghostmap.json"

echo "=== 5. Ground Truth B2: spring-framework-petclinic (profile=jdbc) ==="
run_probe_workload "spring-framework-petclinic" "$root/bench/targets/spring-framework-petclinic" "org.springframework.samples" "org.springframework.samples.petclinic.generated"
run_cli_index "index --ast-only --src bench/targets/spring-framework-petclinic/src/main/java --out bench/out/bench/spring-framework-petclinic-ast.ghostmap.json"
run_cli_index "index --src bench/targets/spring-framework-petclinic/src/main/java --classes bench/targets/spring-framework-petclinic/target/classes --resources bench/targets/spring-framework-petclinic/src/main/resources --spring-profile jdbc --runtime bench/out/bench/spring-framework-petclinic-runtime.jsonl --out bench/out/bench/spring-framework-petclinic-full.ghostmap.json"

echo "=== 6. Compute metrics and publish bench/results.md ==="
"$python_bin" "$root/bench/evaluate.py" \
  --ground-truth "$root/fixtures/haunted-house/ground-truth.json" \
  --hh-ast "$out_dir/haunted-house-ast.ghostmap.json" \
  --hh-static "$out_dir/haunted-house-static.ghostmap.json" \
  --hh-full "$out_dir/haunted-house-full.ghostmap.json" \
  --sp-ast "$out_dir/spring-petclinic-ast.ghostmap.json" \
  --sp-full "$out_dir/spring-petclinic-full.ghostmap.json" \
  --sfp-ast "$out_dir/spring-framework-petclinic-ast.ghostmap.json" \
  --sfp-full "$out_dir/spring-framework-petclinic-full.ghostmap.json" \
  --ghostmap-commit "$ghostmap_commit" \
  --java-version "$java_version" \
  --out-md "$root/bench/results.md" \
  --out-json "$out_dir/results.json"

echo "=== Benchmark complete: bench/results.md ==="
