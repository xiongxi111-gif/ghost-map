package dev.ghostmap.mcp;

import dev.ghostmap.model.Snapshot;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.server.McpSyncResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Shared response envelopes, structured errors, schemas, and byte/item truncation for MCP tools. */
final class McpSupport {
    static final int DEFAULT_MAX_RESPONSE_BYTES = 65_536;
    static final int DEFAULT_MAX_RESULTS = 50;
    static final int MAX_ALLOWED_RESULTS = 500;

    private static final McpJsonMapper MAPPER = McpJsonDefaults.getMapper();

    private McpSupport() {
    }

    static Map<String, Object> base(Snapshot snapshot, String status) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("snapshotId", snapshot.snapshotId());
        value.put("codeVersion", SnapshotIndex.codeVersionValue(snapshot.codeVersion()));
        value.put("status", status);
        return value;
    }

    static McpSyncResponse<McpSchema.CallToolOutcome> ok(String text, Map<String, Object> payload,
                                                         int maxResponseBytes) {
        int size = encodedBytes(payload);
        if (size > maxResponseBytes) {
            return tooLarge(payload, size, maxResponseBytes);
        }
        return respond(text, payload, false);
    }

    static McpSyncResponse<McpSchema.CallToolOutcome> error(Snapshot snapshot, String code, String message) {
        Map<String, Object> payload = base(snapshot, code);
        payload.put("error", Map.of("code", code, "message", message));
        return respond(code + ": " + message, payload, true);
    }

    static McpSyncResponse<McpSchema.CallToolOutcome> ambiguous(Snapshot snapshot, String query,
                                                                List<Map<String, Object>> candidates) {
        Map<String, Object> payload = base(snapshot, "AMBIGUOUS");
        payload.put("query", query);
        payload.put("candidates", candidates);
        payload.put("error", Map.of("code", "AMBIGUOUS",
                "message", "More than one symbol matched '" + query + "'"));
        return respond("AMBIGUOUS: More than one symbol matched '" + query + "'", payload, true);
    }

    static McpSyncResponse<McpSchema.CallToolOutcome> truncatedListResponse(
            Snapshot snapshot, String itemKey, List<Map<String, Object>> allItems,
            Map<String, Object> extraFields, int maxResults, int maxResponseBytes, String summaryPrefix) {
        int totalCount = allItems.size();
        int itemCap = Math.min(totalCount, maxResults);
        List<Map<String, Object>> kept = new ArrayList<>();
        boolean truncatedByCount = totalCount > itemCap;
        boolean truncatedByBytes = false;

        for (int index = 0; index < itemCap; index++) {
            kept.add(allItems.get(index));
            Map<String, Object> probe = buildListPayload(snapshot, itemKey, kept, extraFields, totalCount,
                    truncatedByCount || (index + 1 < totalCount), null);
            if (encodedBytes(probe) > maxResponseBytes) {
                kept.remove(kept.size() - 1);
                truncatedByBytes = true;
                break;
            }
        }

        boolean truncated = truncatedByCount || truncatedByBytes;
        Map<String, Object> payload = buildTruncatedPayload(snapshot, itemKey, kept, extraFields, totalCount,
                truncated, truncatedByBytes, maxResults, maxResponseBytes);
        while (truncated && !kept.isEmpty() && encodedBytes(payload) > maxResponseBytes) {
            kept.remove(kept.size() - 1);
            truncatedByBytes = true;
            payload = buildTruncatedPayload(snapshot, itemKey, kept, extraFields, totalCount,
                    true, true, maxResults, maxResponseBytes);
        }
        int finalBytes = encodedBytes(payload);
        if (finalBytes > maxResponseBytes) {
            return tooLarge(payload, finalBytes, maxResponseBytes);
        }
        String reason = (String) payload.get("truncationReason");
        String text = truncated
                ? summaryPrefix + " (" + kept.size() + " of " + totalCount + "; " + reason + ")"
                : summaryPrefix + " (" + kept.size() + ")";
        return respond(text, payload, false);
    }

    private static Map<String, Object> buildTruncatedPayload(Snapshot snapshot, String itemKey,
                                                             List<Map<String, Object>> kept,
                                                             Map<String, Object> extraFields, int totalCount,
                                                             boolean truncated, boolean truncatedByBytes,
                                                             int maxResults, int maxResponseBytes) {
        String reason = null;
        if (truncated) {
            int dropped = totalCount - kept.size();
            reason = truncatedByBytes
                    ? "Truncated " + dropped + " of " + totalCount + " " + itemKey
                    + " to stay within maxResponseBytes=" + maxResponseBytes
                    : "Truncated " + dropped + " of " + totalCount + " " + itemKey
                    + " to stay within maxResults=" + maxResults;
        }
        return buildListPayload(snapshot, itemKey, kept, extraFields, totalCount, truncated, reason);
    }

    private static Map<String, Object> buildListPayload(Snapshot snapshot, String itemKey,
                                                        List<Map<String, Object>> items,
                                                        Map<String, Object> extraFields,
                                                        int totalCount, boolean truncated, String reason) {
        Map<String, Object> payload = base(snapshot, "OK");
        payload.putAll(extraFields);
        payload.put(itemKey, List.copyOf(items));
        payload.put("totalCount", totalCount);
        payload.put("returnedCount", items.size());
        payload.put("truncated", truncated);
        if (reason != null) {
            payload.put("truncationReason", reason);
        }
        return payload;
    }

    private static McpSyncResponse<McpSchema.CallToolOutcome> tooLarge(Map<String, Object> original,
                                                                       int actualBytes, int maxResponseBytes) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("snapshotId", original.get("snapshotId"));
        payload.put("codeVersion", original.get("codeVersion"));
        payload.put("status", "TOO_LARGE");
        String message = "Result size (" + actualBytes + " bytes) exceeds maxResponseBytes ("
                + maxResponseBytes + "); narrow query parameters";
        payload.put("error", Map.of("code", "TOO_LARGE", "message", message));
        return respond("TOO_LARGE: " + message, payload, true);
    }

    private static McpSyncResponse<McpSchema.CallToolOutcome> respond(String text, Map<String, Object> payload,
                                                                      boolean isError) {
        CallToolResult result = CallToolResult.builder()
                .addContent(TextContent.builder(text).build())
                .structuredContent(Map.copyOf(payload))
                .isError(isError)
                .build();
        return McpSyncResponse.result(result);
    }

    static int encodedBytes(Map<String, Object> payload) {
        try {
            return MAPPER.writeValueAsString(payload).getBytes(StandardCharsets.UTF_8).length;
        } catch (IOException exception) {
            throw new IllegalStateException("failed to encode MCP structured response", exception);
        }
    }

    static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        return Map.of(
                "type", "object",
                "properties", properties,
                "required", required,
                "additionalProperties", false);
    }

    static String optionalString(Map<String, Object> args, String key) {
        if (args == null || !args.containsKey(key) || args.get(key) == null) {
            return null;
        }
        if (!(args.get(key) instanceof String value)) {
            throw new InvalidArgumentException(key + " must be a string");
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String requiredString(Map<String, Object> args, String key) {
        String value = optionalString(args, key);
        if (value == null) {
            throw new InvalidArgumentException(key + " must be a non-blank string");
        }
        return value;
    }

    static double optionalDouble(Map<String, Object> args, String key, double defaultValue, double min, double max) {
        if (args == null || !args.containsKey(key) || args.get(key) == null) {
            return defaultValue;
        }
        Object raw = args.get(key);
        if (!(raw instanceof Number number)) {
            throw new InvalidArgumentException(key + " must be a number");
        }
        double value = number.doubleValue();
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new InvalidArgumentException(key + " must be within [" + min + ", " + max + "]");
        }
        return value;
    }

    static int optionalInt(Map<String, Object> args, String key, int defaultValue, int min, int max) {
        if (args == null || !args.containsKey(key) || args.get(key) == null) {
            return defaultValue;
        }
        Object raw = args.get(key);
        if (!(raw instanceof Number number)) {
            throw new InvalidArgumentException(key + " must be an integer");
        }
        double d = number.doubleValue();
        if (!Double.isFinite(d) || Math.rint(d) != d) {
            throw new InvalidArgumentException(key + " must be an integer");
        }
        int value = number.intValue();
        if (value < min || value > max) {
            throw new InvalidArgumentException(key + " must be within [" + min + ", " + max + "]");
        }
        return value;
    }

    static final class InvalidArgumentException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        InvalidArgumentException(String message) {
            super(message);
        }
    }
}
