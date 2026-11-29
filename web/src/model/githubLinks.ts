import type { CodeVersion, EvidenceItem, SourceLocation } from "./types";

const INVALID_COMMITS = new Set(["", "UNVERSIONED", "UNKNOWN"]);

/**
 * Resolve a clickable GitHub line URL from an already-computed {@code loc.url}
 * or from {@code codeVersion} + repo-relative {@code loc.file:line}.
 * Mirrors {@code CardBuilder.githubUrl} and returns {@code undefined} for unsafe
 * or non-GitHub inputs (e.g. {@code .class}, {@code ..}, absolute paths).
 */
export function buildGitHubLineUrl(
  codeVersion: CodeVersion | null | undefined,
  loc: SourceLocation | null | undefined,
): string | undefined {
  if (!loc) {
    return undefined;
  }
  if (loc.url && isSafeHttpUrl(loc.url)) {
    return loc.url;
  }
  if (!codeVersion) {
    return undefined;
  }
  const repo = codeVersion.repo?.trim() ?? "";
  const commit = codeVersion.commit?.trim() ?? "";
  if (!repo || INVALID_COMMITS.has(commit)) {
    return undefined;
  }
  if (!repo.startsWith("https://github.com/") && !repo.startsWith("http://github.com/")) {
    return undefined;
  }
  const normalized = loc.file.replace(/\\/g, "/").trim();
  if (
    !normalized ||
    normalized.startsWith("/") ||
    normalized.includes("..") ||
    normalized.includes(" ") ||
    normalized.includes("!/") ||
    normalized.endsWith(".class") ||
    !normalized.includes("/")
  ) {
    return undefined;
  }
  let base = repo.endsWith(".git") ? repo.slice(0, -4) : repo;
  while (base.endsWith("/")) {
    base = base.slice(0, -1);
  }
  const safeLine = Number.isFinite(loc.line) && loc.line >= 1 ? Math.floor(loc.line) : 1;
  return `${base}/blob/${commit}/${normalized}#L${safeLine}`;
}

export function evidenceLocation(item: EvidenceItem): SourceLocation | undefined {
  if (item.file && typeof item.line === "number" && item.line > 0) {
    return { file: item.file, line: item.line };
  }
  return undefined;
}

export function formatLocationLabel(loc: SourceLocation | null | undefined): string {
  if (!loc) {
    return "unknown";
  }
  const normalized = loc.file.replace(/\\/g, "/");
  const shortFile = normalized.split("/").slice(-2).join("/");
  return `${shortFile}:${Math.max(1, Math.floor(loc.line))}`;
}

function isSafeHttpUrl(url: string): boolean {
  return url.startsWith("https://") || url.startsWith("http://");
}
