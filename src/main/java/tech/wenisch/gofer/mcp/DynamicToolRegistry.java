package tech.wenisch.gofer.mcp;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tech.wenisch.gofer.event.CatalogChangedEvent;
import tech.wenisch.gofer.service.CatalogService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the MCP tool list in step with the catalog: the four fixed tools are always there, and one
 * {@code get_<name>} tool per approved binary comes and goes as admins approve and revoke. Clients
 * that listen for {@code tools/list_changed} pick the change up live.
 */
@Slf4j
@Component
public class DynamicToolRegistry {

    private final ObjectProvider<McpSyncServer> serverProvider;
    private final CatalogService catalog;
    private final GoferToolFactory factory;

    /** Tool name to a fingerprint of what is registered, so unchanged tools are left alone. */
    private final Map<String, String> registered = new HashMap<>();

    public DynamicToolRegistry(ObjectProvider<McpSyncServer> serverProvider, CatalogService catalog,
                               GoferToolFactory factory) {
        this.serverProvider = serverProvider;
        this.catalog = catalog;
        this.factory = factory;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        refresh();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCatalogChanged(CatalogChangedEvent event) {
        refresh();
    }

    /** The names of the tools currently offered, for the admin UI. */
    public synchronized List<String> toolNames() {
        return new ArrayList<>(registered.keySet());
    }

    public synchronized void refresh() {
        McpSyncServer server = serverProvider.getIfAvailable();
        if (server == null) {
            return;
        }
        try {
            Map<String, SyncToolSpecification> desired = new LinkedHashMap<>();
            factory.coreTools().forEach(spec -> desired.put(spec.tool().name(), spec));
            catalog.servableByTool().forEach((tool, items) -> {
                SyncToolSpecification spec = factory.dynamicTool(tool, items);
                if (spec != null && !desired.containsKey(spec.tool().name())) {
                    desired.put(spec.tool().name(), spec);
                }
            });

            boolean changed = false;
            Set<String> stale = new LinkedHashSet<>(registered.keySet());
            stale.removeAll(desired.keySet());
            for (String name : stale) {
                server.removeTool(name);
                registered.remove(name);
                changed = true;
            }
            for (Map.Entry<String, SyncToolSpecification> e : desired.entrySet()) {
                String fingerprint = fingerprint(e.getValue().tool());
                String current = registered.get(e.getKey());
                if (fingerprint.equals(current)) {
                    continue;
                }
                if (current != null) {
                    server.removeTool(e.getKey());
                }
                server.addTool(e.getValue());
                registered.put(e.getKey(), fingerprint);
                changed = true;
            }
            if (changed) {
                // addTool and removeTool already tell connected clients that the list changed.
                log.info("MCP tools updated: {}", registered.keySet());
            }
        } catch (RuntimeException e) {
            log.warn("Could not update the MCP tool list: {}", e.getMessage(), e);
        }
    }

    private static String fingerprint(McpSchema.Tool tool) {
        return tool.description() + "|" + tool.inputSchema();
    }
}
