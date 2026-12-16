package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import io.casehub.rule.language.api.CheckScope;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.api.tree.BindingId;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ReflexActionResolverTest {

    private static final String NAMESPACE = "household";

    @Test
    void resolves_auto_execute_to_mcp_normalised() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of("roomId"));
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.99),
                Map.of("roomId", "living-room"), 0));
        var registry = stubRegistry(new ToolMapping(
                "toggle-light", NAMESPACE, "household_toggleLight", Map.of()));

        var resolver = new ReflexActionResolver(normaliser, registry, NAMESPACE);
        var scope = CheckScope.singleSubject(new TypeId("household", "Room"));

        var result = resolver.resolve("turn on the lights in the living room", scope);

        assertNotNull(result);
        assertInstanceOf(ActionResolution.McpNormalised.class, result);
        var mcp = (ActionResolution.McpNormalised) result;
        assertEquals("household_toggleLight", mcp.toolName());
        assertEquals("turn on the lights in the living room", mcp.sourceText());
    }

    @Test
    void rejects_confirm_band() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of("roomId"));
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.85),
                Map.of(), 0));
        var registry = stubRegistry(new ToolMapping(
                "toggle-light", NAMESPACE, "household_toggleLight", Map.of()));

        var resolver = new ReflexActionResolver(normaliser, registry, NAMESPACE);
        var result = resolver.resolve("turn on the lights",
                CheckScope.singleSubject(new TypeId("household", "Room")));

        assertNull(result);
    }

    @Test
    void rejects_unresolved() {
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Unresolved(text);
        var resolver = new ReflexActionResolver(normaliser,
                stubEmptyRegistry(), NAMESPACE);
        var result = resolver.resolve("gibberish",
                CheckScope.singleSubject(new TypeId("test", "Thing")));

        assertNull(result);
    }

    @Test
    void rejects_no_tool_mapping() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of());
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.99), Map.of(), 0));

        var resolver = new ReflexActionResolver(normaliser, stubEmptyRegistry(), NAMESPACE);
        var result = resolver.resolve("toggle lights",
                CheckScope.singleSubject(new TypeId("test", "Thing")));

        assertNull(result);
    }

    @Test
    void maps_scope_bindings_to_parameter_template() {
        var intent = new AtomicIntent("toggle-light", NAMESPACE, Set.of("roomId"));
        var normaliser = stubNormaliser(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.99),
                Map.of("roomId", "Room"), 0));
        var registry = stubRegistry(new ToolMapping(
                "toggle-light", NAMESPACE, "household_toggleLight", Map.of()));

        var resolver = new ReflexActionResolver(normaliser, registry, NAMESPACE);
        var scope = new CheckScope(List.of(
                new CheckScope.ScopeEntry(
                        new BindingId(0), new TypeId("household", "Room"),
                        "room", false)));

        var result = resolver.resolve("turn on the lights in the room", scope);
        assertNotNull(result);
        var mcp = (ActionResolution.McpNormalised) result;
        assertEquals("$0", mcp.parameterTemplate().get("roomId"));
    }

    private IntentNormaliser stubNormaliser(IntentResolution resolution) {
        return (text, namespace) -> resolution;
    }

    private ToolMappingRegistry stubRegistry(ToolMapping mapping) {
        return new ToolMappingRegistry() {
            @Override public void register(ToolMapping m) {}
            @Override public Optional<ToolMapping> resolve(String intentName, String namespace) {
                return Optional.of(mapping);
            }
            @Override public Set<ToolMapping> allMappings(String namespace) {
                return Set.of(mapping);
            }
        };
    }

    private ToolMappingRegistry stubEmptyRegistry() {
        return new ToolMappingRegistry() {
            @Override public void register(ToolMapping m) {}
            @Override public Optional<ToolMapping> resolve(String intentName, String namespace) {
                return Optional.empty();
            }
            @Override public Set<ToolMapping> allMappings(String namespace) {
                return Set.of();
            }
        };
    }
}
