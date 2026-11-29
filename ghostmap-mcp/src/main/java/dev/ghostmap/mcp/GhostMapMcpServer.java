package dev.ghostmap.mcp;

import dev.ghostmap.model.Snapshot;
import dev.ghostmap.model.SnapshotJson;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.modern.McpSchema;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.transport.StdioMcpTransport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Runnable, read-only Ghost Map MCP server using newline-delimited stdio. */
public final class GhostMapMcpServer {
    static final String VERSION = "0.1.0";

    private GhostMapMcpServer() {
    }

    public static void main(String[] args) {
        try {
            ServerConfig config = parseArgs(args);
            Snapshot snapshot = loadSnapshot(config.snapshotPath());
            McpJsonMapper mapper = McpJsonDefaults.getMapper();
            McpServer server = createServer(snapshot, mapper, config.maxResponseBytes());
            StdioMcpTransport transport = new StdioMcpTransport(server, mapper);
            try {
                transport.start().block();
            } finally {
                server.closeGracefully();
                transport.closeGracefully().block();
            }
        } catch (IllegalArgumentException | IOException exception) {
            System.err.println("ghostmap-mcp: " + exception.getMessage());
            System.err.println("usage: java -jar ghostmap-mcp-all.jar --snapshot <snapshot.ghostmap.json> [--max-bytes <bytes>]");
            System.exit(2);
        }
    }

    static McpServer createServer(Snapshot snapshot, McpJsonMapper mapper) {
        return createServer(snapshot, mapper, McpSupport.DEFAULT_MAX_RESPONSE_BYTES);
    }

    static McpServer createServer(Snapshot snapshot, McpJsonMapper mapper, int maxResponseBytes) {
        GhostMapToolRepository tools = new GhostMapToolRepository(new SnapshotIndex(snapshot), maxResponseBytes);
        return McpServer.builder()
                .serverInfo(McpSchema.Implementation.builder("ghostmap-mcp", VERSION).build())
                .instructions("Read-only evidence-graded queries over the loaded Ghost Map snapshot.")
                .jsonMapper(mapper)
                .feature(ToolsFeature.ofSync(tools))
                .build();
    }

    static Snapshot loadSnapshot(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("snapshot is not a regular file: " + path);
        }
        String json = Files.readString(path, StandardCharsets.UTF_8);
        try {
            return SnapshotJson.fromJson(json);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("invalid snapshot " + path + ": " + exception.getMessage(), exception);
        }
    }

    static Path snapshotPath(String[] args) {
        return parseArgs(args).snapshotPath();
    }

    static ServerConfig parseArgs(String[] args) {
        if (args == null || args.length == 0) {
            throw new IllegalArgumentException("--snapshot <path> is required");
        }
        Path snapshot = null;
        int maxBytes = McpSupport.DEFAULT_MAX_RESPONSE_BYTES;
        for (int index = 0; index < args.length; index++) {
            String arg = args[index];
            if ("--snapshot".equals(arg) && index + 1 < args.length && !args[index + 1].isBlank()) {
                snapshot = Path.of(args[++index]);
            } else if ("--max-bytes".equals(arg) && index + 1 < args.length) {
                try {
                    maxBytes = Integer.parseInt(args[++index]);
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("--max-bytes must be an integer");
                }
                if (maxBytes < 256) {
                    throw new IllegalArgumentException("--max-bytes must be at least 256");
                }
            } else {
                throw new IllegalArgumentException("unexpected or incomplete option: " + arg);
            }
        }
        if (snapshot == null) {
            throw new IllegalArgumentException("--snapshot <path> is required");
        }
        return new ServerConfig(snapshot, maxBytes);
    }

    record ServerConfig(Path snapshotPath, int maxResponseBytes) {
    }
}
