import { useEffect } from "react";

interface HelpModalProps {
  open: boolean;
  onClose: () => void;
}

export function HelpModal({ open, onClose }: HelpModalProps) {
  useEffect(() => {
    if (!open) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.preventDefault();
        onClose();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  return (
    <div
      className="modal-backdrop"
      role="presentation"
      onClick={(event) => {
        if (event.target === event.currentTarget) onClose();
      }}
    >
      <div
        className="help-modal"
        role="dialog"
        aria-modal="true"
        aria-labelledby="help-modal-title"
      >
        <div className="help-modal-header">
          <div>
            <h2 id="help-modal-title">How to Use the Séance Room</h2>
            <p className="muted help-lead">
              Ghost Map compares source-only syntax trees (AST) against a 4-layer map
              (AST + Bytecode + Spring Wiring + Runtime probe) so hidden calls and dynamic
              blind spots become visible.
            </p>
          </div>
          <button
            type="button"
            className="icon-btn"
            aria-label="Close guide"
            onClick={onClose}
          >
            ✕
          </button>
        </div>

        <div className="help-modal-body">
          <section className="help-section">
            <h3>3-Step Walkthrough</h3>
            <ol className="help-steps">
              <li>
                <strong>Pick a codebase &amp; entry point:</strong> Choose one of the three
                published targets in the top-left menu, then click any route or entry method in
                the left <em>Entries</em> panel.
              </li>
              <li>
                <strong>Reveal AST blind spots:</strong> Use the centered{" "}
                <code>AST-only (L1)</code> vs <code>Ghost Map (4 layers)</code> switch to see
                which calls source parsing misses (Lombok getters, Spring XML/DI wiring,
                Spring Data proxies, runtime phantoms, and dynamic gaps).
              </li>
              <li>
                <strong>Inspect evidence &amp; source lines:</strong> Open the right{" "}
                <em>Inspector</em> to trace step-by-step hops in <strong>Card</strong>, inspect
                per-layer proof in <strong>Evidence</strong> (by clicking any node or edge), or
                filter everything AST missed in <strong>AST Missed</strong>. Click any file link
                to open the exact pinned commit line on GitHub.
              </li>
            </ol>
          </section>

          <section className="help-section">
            <h3>Reading the Graph</h3>
            <div className="help-legend-grid">
              <div className="help-legend-row">
                <span className="swatch swatch-confirmed" />
                <div>
                  <strong>Confirmed</strong> (solid green) — predicted statically and observed
                  at runtime.
                </div>
              </div>
              <div className="help-legend-row">
                <span className="swatch swatch-predicted" />
                <div>
                  <strong>Predicted / Wiring</strong> (dashed amber/violet) — resolved via
                  bytecode or Spring XML/annotation wiring.
                </div>
              </div>
              <div className="help-legend-row">
                <span className="swatch swatch-candidate" />
                <div>
                  <strong>Candidate</strong> (dotted slate) — possible static target with lower
                  confidence.
                </div>
              </div>
              <div className="help-legend-row">
                <span className="swatch swatch-phantom" />
                <div>
                  <strong>Phantom</strong> (glowing green) — executed at runtime with no static
                  prediction (measured blind spot).
                </div>
              </div>
              <div className="help-legend-row">
                <span className="swatch swatch-unresolved" />
                <div>
                  <strong>Unresolved ghost</strong> (coral dashed → diamond) — dynamic site like{" "}
                  <code>getBean(var)</code> or reflection flagged honestly instead of silently
                  skipped.
                </div>
              </div>
            </div>
            <p className="muted help-footnote">
              Edge opacity encodes confidence (0–100%). Switch between{" "}
              <strong>Selected entry</strong> (clean call flow) and{" "}
              <strong>Full graph</strong> (whole repository cluster) directly in the graph bar.
            </p>
          </section>

          <section className="help-section">
            <h3>Workspace Controls &amp; Shortcuts</h3>
            <div className="shortcut-grid">
              <div className="shortcut-item">
                <kbd>[</kbd>
                <span>Toggle left Entries &amp; Report panel</span>
              </div>
              <div className="shortcut-item">
                <kbd>]</kbd>
                <span>Toggle right Inspector panel</span>
              </div>
              <div className="shortcut-item">
                <kbd>F</kbd>
                <span>Expand graph full-width (collapse both panels)</span>
              </div>
              <div className="shortcut-item">
                <kbd>0</kbd>
                <span>Fit graph to viewport</span>
              </div>
              <div className="shortcut-item">
                <kbd>?</kbd>
                <span>Open or close this guide</span>
              </div>
              <div className="shortcut-item">
                <kbd>Esc</kbd>
                <span>Close popovers or clear graph selection</span>
              </div>
            </div>
          </section>
        </div>

        <div className="help-modal-footer">
          <span className="muted">
            Tip: Load your own <code>ghostmap.snapshot/v1</code> JSON from the{" "}
            <strong>Filters</strong> menu.
          </span>
          <button type="button" className="btn-primary" onClick={onClose}>
            Got it
          </button>
        </div>
      </div>
    </div>
  );
}
