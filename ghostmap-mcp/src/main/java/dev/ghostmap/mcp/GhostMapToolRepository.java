package dev.ghostmap.mcp;

import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Read-only MCP tool catalogue exposing all tools defined in {@code design.md}. */
final class GhostMapToolRepository implements McpSyncToolRepository {
    private final Map<String, McpSyncTool> toolsByName;
    private final List<McpSchemaToolDef> orderedDefinitions;

    GhostMapToolRepository(SnapshotIndex index) {
        this(index, McpSupport.DEFAULT_MAX_RESPONSE_BYTES);
    }

    GhostMapToolRepository(SnapshotIndex index, int maxResponseBytes) {
        if (index == null) {
            throw new NullPointerException("index");
        }
        if (maxResponseBytes < 256) {
            throw new IllegalArgumentException("maxResponseBytes must be at least 256");
        }
        Map<String, McpSyncTool> map = new LinkedHashMap<>();
        List<McpSyncTool> tools = new GhostMapTools(index, maxResponseBytes).allTools();
        for (McpSyncTool tool : tools) {
            map.put(tool.definition().name(), tool);
        }
        this.toolsByName = Map.copyOf(map);
        this.orderedDefinitions = tools.stream()
                .map(tool -> new McpSchemaToolDef(tool.definition()))
                .toList();
    }

    @Override
    public ToolsPage list(McpRequestContext context, String cursor) {
        if (cursor != null && !cursor.isBlank()) {
            return ToolsPage.of(List.of());
        }
        return ToolsPage.of(orderedDefinitions.stream().map(McpSchemaToolDef::definition).toList());
    }

    @Override
    public McpSyncTool find(McpRequestContext context, String name) {
        return name == null ? null : toolsByName.get(name);
    }

    private record McpSchemaToolDef(io.modelcontextprotocol.modern.McpSchema.Tool definition) {
    }
}
