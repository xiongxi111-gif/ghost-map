#!/usr/bin/env node
/**
 * Live stdio MCP demo driver for Task 21 (2:10-2:35 shot in docs/demo-script.md).
 * Launches the real shaded ghostmap-mcp-all.jar over newline-delimited JSON-RPC stdio
 * and prints the live responses for tools/list, ghostmap_status, who_injects,
 * get_transaction_card, and list_unresolved.
 */
import { spawn } from "node:child_process";
import { createInterface } from "node:readline";
import { resolve } from "node:path";

const jarPath = resolve(process.cwd(), "ghostmap-mcp/target/ghostmap-mcp-all.jar");
const snapshotPath = resolve(
  process.cwd(),
  process.argv[2] || "snapshots/haunted-house.ghostmap.json",
);
const javaCmd = process.env.JAVA_HOME
  ? resolve(process.env.JAVA_HOME, "bin", process.platform === "win32" ? "java.exe" : "java")
  : "java";

const proc = spawn(javaCmd, ["-jar", jarPath, "--snapshot", snapshotPath], {
  stdio: ["pipe", "pipe", "pipe"],
});

proc.stderr.on("data", (chunk) => {
  const text = chunk.toString().trim();
  if (text && !text.startsWith("SLF4J")) {
    process.stderr.write(`[mcp-stderr] ${text}\n`);
  }
});

const rl = createInterface({ input: proc.stdout });
const pending = new Map();

rl.on("line", (line) => {
  const trimmed = line.trim();
  if (!trimmed) return;
  const msg = JSON.parse(trimmed);
  if (msg.id !== undefined && pending.has(msg.id)) {
    const resolveFn = pending.get(msg.id);
    pending.delete(msg.id);
    resolveFn(msg);
  }
});

let nextId = 1;
const META = {
  "io.modelcontextprotocol/protocolVersion": "2026-07-28",
  "io.modelcontextprotocol/clientCapabilities": {},
};

function rpc(method, params) {
  const id = nextId++;
  return new Promise((resolveFn, rejectFn) => {
    const timer = setTimeout(() => rejectFn(new Error(`Timeout waiting for ${method}`)), 15000);
    pending.set(id, (msg) => {
      clearTimeout(timer);
      resolveFn(msg);
    });
    proc.stdin.write(`${JSON.stringify({ jsonrpc: "2.0", id, method, params })}\n`);
  });
}

async function main() {
  console.log(`$ ${javaCmd} -jar ghostmap-mcp/target/ghostmap-mcp-all.jar --snapshot ${snapshotPath}\n`);

  await rpc("initialize", {
    protocolVersion: "2025-03-26",
    capabilities: {},
    clientInfo: { name: "ghostmap-demo-client", version: "0.1.0" },
  });
  proc.stdin.write(`${JSON.stringify({ jsonrpc: "2.0", method: "notifications/initialized", params: {} })}\n`);

  const list = await rpc("tools/list", { _meta: META });
  const toolNames = list.result.tools.map((t) => t.name);
  console.log(`1) tools/list (${toolNames.length} tools):\n   ${toolNames.join(", ")}\n`);

  const status = await rpc("tools/call", { name: "ghostmap_status", arguments: {}, _meta: META });
  const sc = status.result.structuredContent;
  console.log(
    `2) ghostmap_status:\n   status=${sc.status} commit=${sc.codeVersion.commit.slice(0, 7)} layers=${sc.layersRun.join("+")} nodes=${sc.nodeCount} edges=${sc.edgeCount}\n`,
  );

  const who = await rpc("tools/call", {
    name: "who_injects",
    arguments: { beanOrType: "rattlingAnnouncer" },
    _meta: META,
  });
  const whoChains = who.result.structuredContent.chains;
  console.log("3) who_injects(beanOrType=\"rattlingAnnouncer\"):");
  for (const chain of whoChains) {
    const parents = chain.xmlParentInheritance.map((p) => p.id).join(" -> ");
    console.log(
      `   injector=${chain.injector.id} -> injected=${chain.injected.id} | xmlParentInheritance=[${parents}] | conf=${chain.injectionEdge.confidence}`,
    );
  }
  console.log("");

  const card = await rpc("tools/call", {
    name: "get_transaction_card",
    arguments: {
      entry: "m:dev.ghostmap.fixtures.hauntedhouse.HauntedHouseTour#visit(Ljava/lang/String;)Ljava/lang/String;",
    },
    _meta: META,
  });
  const cardData = card.result.structuredContent.card;
  console.log(
    `4) get_transaction_card(HauntedHouseTour#visit):\n   schema=${cardData.schema} hops=${cardData.hops.length} gaps=${cardData.gaps.length} touches=[${cardData.summary.touches.join(", ")}]`,
  );
  for (const hop of cardData.hops.slice(0, 5)) {
    console.log(
      `   [seq=${hop.seq} ${hop.role}] ${hop.nodeId} (${hop.provenance.join("+")}, conf=${hop.confidence.toFixed(2)})`,
    );
  }
  console.log("");

  const unresolved = await rpc("tools/call", {
    name: "list_unresolved",
    arguments: {},
    _meta: META,
  });
  const sites = unresolved.result.structuredContent.unresolved;
  console.log(`5) list_unresolved (${sites.length} explicit ghost sites):`);
  for (const site of sites) {
    console.log(
      `   [${site.dispatch}] ${site.siteId}${site.partialKey ? ` key=${site.partialKey}` : ""} phantoms=${JSON.stringify(site.phantomsObserved)}`,
    );
  }

  proc.stdin.end();
  proc.kill();
}

main().catch((err) => {
  console.error(err);
  proc.kill();
  process.exit(1);
});
