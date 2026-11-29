# Kiroween 2026 Submission Checklist — Ghost Map

Deadline: **Fri Dec 4, 2026 2:00 PM PT** (Beijing Sat Dec 5 06:00). Internal target: **Dec 4 12:00 PT**.
Category: **Frankenstein** · Repository: `https://github.com/xiongxi111-gif/ghost-map`

## Verified & Complete (Repo / Automated Checks)

- [x] **Public repository**: Verified `https://github.com/xiongxi111-gif/ghost-map` returns **HTTP 200** (public).
- [x] **OSI licence present**: Root [`LICENSE`](../LICENSE) is Apache-2.0 (GitHub About sidebar auto-detects `Apache-2.0`).
- [x] **`/.kiro` committed and not gitignored**: Verified **10 tracked files** under `/.kiro/` (`specs/`, `steering/`, `hooks/`, `settings/mcp.json`); `.gitignore` explicitly excludes `/.kiro`.
- [x] **Category (`Frankenstein`) documented**: Stated in [`README.md`](../README.md) and [`docs/project-description.md`](project-description.md).
- [x] **Pre-existing code disclosure**: Explicitly recorded as **"Pre-existing code: none."** in [`README.md`](../README.md) and [`docs/project-description.md`](project-description.md), with all OSS dependencies and licences tabulated.
- [x] **Clean-room compliance**: Zero proprietary or private inputs anywhere in the repository; all demos use public Apache-2.0 repositories (`spring-petclinic`, `spring-framework-petclinic`) plus our synthetic `fixtures/haunted-house`.
- [x] **Reproducible benchmark published**: [`bench/run.sh`](../bench/run.sh) executed cleanly at pinned commits; honest numbers published in [`bench/results.md`](../bench/results.md) and mirrored verbatim in [`README.md`](../README.md), [`docs/demo-script.md`](demo-script.md), and [`docs/project-description.md`](project-description.md).
- [x] **Kiro usage write-up completed**: [`docs/kiro-usage.md`](kiro-usage.md) filled in honestly (no placeholders, no fabricated IDE screens).
- [x] **Demo storyboard & live stdio MCP runner ready**: [`docs/demo-script.md`](demo-script.md) (frozen numbers, ≤ 2:45 shot list) and [`scripts/demo-mcp-session.mjs`](../scripts/demo-mcp-session.mjs) verified live against `ghostmap-mcp/target/ghostmap-mcp-all.jar`.
- [x] **Static web UI + 3 published demo targets + GitHub Pages workflow ready**:
  - `web/public/data/` publishes 4-layer snapshots + schema-validated cards for `haunted-house`, `spring-petclinic`, and `spring-framework-petclinic` plus `targets.json`.
  - `.github/workflows/pages.yml` builds and deploys `web/dist` via official GitHub Pages Actions (`configure-pages@v5`, `upload-pages-artifact@v3`, `deploy-pages@v4`).
  - Verified green: `./mvnw -B verify`, `npm --prefix web test` (9/9 passing including `fast-check`), `npm --prefix web run build`.

## Pending Owner Actions (Required Before Submission)

- [ ] **Push `main` to GitHub**: Local commits for Tasks 19–23 have not been pushed (`git push origin main`).
- [ ] **Enable GitHub Pages & verify live app URL**:
  - Current live check on `https://xiongxi111-gif.github.io/ghost-map/` returned **HTTP 404** (expected until `main` is pushed and Pages is enabled).
  - In GitHub repo **Settings → Pages**, set **Source** to **GitHub Actions**, wait for `.github/workflows/pages.yml` to succeed, then verify `https://xiongxi111-gif.github.io/ghost-map/` returns HTTP 200 and loads all 3 targets.
- [ ] **Verify Apache-2.0 licence badge in GitHub About**: Confirm GitHub's repository About sidebar displays `Apache-2.0 license` after push.
- [ ] **Record & upload ≤ 3:00 demo video (Public on YouTube)**:
  - No local screen-recording encoder (`ffmpeg`) or YouTube upload credentials exist in the automated environment.
  - Record ≤ 3:00 following [`docs/demo-script.md`](demo-script.md) (using the live séance room + `node scripts/demo-mcp-session.mjs` or MCP Inspector), upload as **Public** on YouTube with captions, and paste the URL into Devpost.
- [ ] **Submit on Devpost**:
  - Category: **Frankenstein**
  - Project description: copy/adapt from [`docs/project-description.md`](project-description.md)
  - Repo URL: `https://github.com/xiongxi111-gif/ghost-map`
  - Live App URL: `https://xiongxi111-gif.github.io/ghost-map/` (once verified live)
  - Video URL: YouTube public link (≤ 3:00)
- [ ] **Optional bonus**: Publish a short blog post or `#KiroweenHackathon26` social post linking the repo, live séance room, and benchmark.
