package dev.ghostmap.model;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Immutable, versioned transaction card derived from one snapshot entry point. */
public record TransactionCard(String schema, String cardId, String snapshotId, CardCodeVersion codeVersion,
                              CardEntry entry, List<CardHop> hops, List<CardGap> gaps, CardSummary summary) {
    public static final String SCHEMA = "ghostmap.card/v1";

    public TransactionCard {
        if (!SCHEMA.equals(schema)) {
            throw new IllegalArgumentException("unsupported card schema: " + schema);
        }
        ModelChecks.nonBlank(cardId, "cardId");
        CodeVersion.requireSha256(snapshotId, "snapshotId");
        if (codeVersion == null || entry == null || summary == null) {
            throw new NullPointerException("card metadata must not be null");
        }
        hops = ModelChecks.immutableList(hops, "hops");
        gaps = ModelChecks.immutableList(gaps, "gaps");
    }

    public enum EntryKind {
        HTTP,
        XML_MAPPING,
        MAIN,
        SCHEDULED,
        LISTENER
    }

    public enum CardRole {
        ENTRY,
        CONTROLLER,
        SERVICE,
        DAO,
        DB,
        EXTERNAL,
        OTHER
    }

    public enum AspectKind {
        EXTERNAL_CALL,
        DB_ACCESS,
        CONFIG,
        TRANSACTION,
        BRANCH,
        SECURITY,
        ASYNC
    }

    public record CardCodeVersion(Optional<String> repo, String commit, boolean dirty, String classHash) {
        public CardCodeVersion {
            if (repo == null) {
                throw new NullPointerException("repo");
            }
            repo.ifPresent(value -> ModelChecks.nonBlank(value, "repo"));
            ModelChecks.nonBlank(commit, "commit");
            CodeVersion.requireSha256(classHash, "classHash");
        }

        public static CardCodeVersion from(CodeVersion version) {
            if (version == null) {
                throw new NullPointerException("version");
            }
            return new CardCodeVersion(Optional.of(version.repo()), version.commit(), version.dirty(),
                    version.classHash());
        }
    }

    public record CardEntry(String nodeId, EntryKind kind, String trigger) {
        public CardEntry {
            ModelChecks.nonBlank(nodeId, "entry.nodeId");
            if (kind == null) {
                throw new NullPointerException("entry.kind");
            }
            ModelChecks.nonBlank(trigger, "entry.trigger");
        }
    }

    public record CardLocation(String file, int line, Optional<String> url) {
        public CardLocation(String file, int line) {
            this(file, line, Optional.empty());
        }

        public CardLocation {
            ModelChecks.nonBlank(file, "loc.file");
            ModelChecks.positive(line, "loc.line");
            if (url == null) {
                throw new NullPointerException("loc.url");
            }
            url.ifPresent(CardLocation::requireValidUri);
        }

        private static void requireValidUri(String value) {
            ModelChecks.nonBlank(value, "loc.url");
            URI uri = URI.create(value);
            if (!uri.isAbsolute()) {
                throw new IllegalArgumentException("loc.url must be an absolute URI: " + value);
            }
        }
    }

    public record CardAspect(AspectKind kind, String detail, Optional<CardLocation> loc) {
        public CardAspect {
            if (kind == null || loc == null) {
                throw new NullPointerException("aspect fields must not be null");
            }
            ModelChecks.nonBlank(detail, "aspect.detail");
        }
    }

    public record CardHop(int seq, int depth, String nodeId, CardRole role, CardLocation loc,
                          Optional<String> viaEdge, Set<LayerId> provenance, double confidence,
                          List<CardAspect> aspects) {
        public CardHop {
            if (seq < 0) {
                throw new IllegalArgumentException("hop.seq must not be negative");
            }
            if (depth < 0) {
                throw new IllegalArgumentException("hop.depth must not be negative");
            }
            ModelChecks.nonBlank(nodeId, "hop.nodeId");
            if (role == null || loc == null || viaEdge == null) {
                throw new NullPointerException("hop fields must not be null");
            }
            viaEdge.ifPresent(edge -> ModelChecks.nonBlank(edge, "hop.viaEdge"));
            provenance = ModelChecks.immutableSet(provenance, "hop.provenance");
            confidence = ModelChecks.confidence(confidence);
            aspects = ModelChecks.immutableList(aspects, "hop.aspects");
        }
    }

    public record CardGap(String siteId, String dispatch, String fromNodeId, CardLocation loc,
                          Optional<String> partialKey, List<String> phantomsObserved) {
        public CardGap {
            ModelChecks.nonBlank(siteId, "gap.siteId");
            ModelChecks.nonBlank(dispatch, "gap.dispatch");
            ModelChecks.nonBlank(fromNodeId, "gap.fromNodeId");
            if (loc == null || partialKey == null) {
                throw new NullPointerException("gap fields must not be null");
            }
            partialKey.ifPresent(key -> ModelChecks.nonBlank(key, "gap.partialKey"));
            phantomsObserved = ModelChecks.immutableList(phantomsObserved, "gap.phantomsObserved");
            phantomsObserved.forEach(phantom -> ModelChecks.nonBlank(phantom, "gap.phantomsObserved element"));
        }
    }

    public record CardSummary(int hopCount, double minConfidence, List<String> touches) {
        public CardSummary {
            if (hopCount < 0) {
                throw new IllegalArgumentException("summary.hopCount must not be negative");
            }
            minConfidence = ModelChecks.confidence(minConfidence);
            touches = ModelChecks.immutableList(touches, "summary.touches");
            touches.forEach(touch -> ModelChecks.nonBlank(touch, "summary.touches element"));
        }
    }
}
