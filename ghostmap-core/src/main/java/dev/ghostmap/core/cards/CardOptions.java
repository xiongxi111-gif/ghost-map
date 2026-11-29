package dev.ghostmap.core.cards;

/** Configuration controlling transaction-card traversal thresholds. */
public record CardOptions(double minConfidence, int maxDepth) {
    public static final double DEFAULT_MIN_CONFIDENCE = 0.5;
    public static final int DEFAULT_MAX_DEPTH = 8;
    public static final CardOptions DEFAULT = new CardOptions(DEFAULT_MIN_CONFIDENCE, DEFAULT_MAX_DEPTH);

    public CardOptions {
        if (!Double.isFinite(minConfidence) || minConfidence < 0.0 || minConfidence > 1.0) {
            throw new IllegalArgumentException("minConfidence must be in [0, 1]");
        }
        if (maxDepth < 0) {
            throw new IllegalArgumentException("maxDepth must not be negative");
        }
    }
}
