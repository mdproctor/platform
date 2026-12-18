package io.casehub.platform.agent.config;

import io.casehub.platform.api.credentials.LlmCredentialStore;
import io.casehub.platform.api.model.CostTier;
import io.casehub.platform.api.model.ModelChain;
import io.casehub.platform.api.model.ModelDescriptor;
import io.casehub.platform.api.model.ModelLocality;
import io.casehub.platform.api.model.ModelQuery;
import io.casehub.platform.api.model.ModelTier;
import io.casehub.platform.api.model.MutableModelRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class AgentManifestProcessorTest {

    private final TestCredentialStore credStore = new TestCredentialStore();
    private final TestModelRegistry               registry         = new TestModelRegistry();
    private final AgentManifestCredentialResolver credResolver     = new AgentManifestCredentialResolver(ref -> Map.of());
    private final List<String>                    reconciledModels = new ArrayList<>();
    private final LocalModelReconciler reconciler = reconciledModels::add;

    private AgentManifestProcessor processor(Map<String, List<String>> vendorReqs) {
        return new AgentManifestProcessor(credStore, registry, credResolver, vendorReqs, reconciler);
    }

    @Test
    void processStoresCredentialsWithCloudPrefix() {
        var manifest = new AgentManifest(
                List.of(),
                List.of(new ProviderDeclaration("anthropic", "env:ANTHROPIC_API_KEY", null)),
                List.of(), Map.of(), List.of(), null, Map.of());

        var envResolver = new AgentManifestCredentialResolver(ref -> Map.of()) {
            @Override
            public String resolve(CredentialRef ref) {
                return "sk-test-123";
            }
        };
        var proc = new AgentManifestProcessor(credStore, registry, envResolver,
                                              Map.of("anthropic", List.of("api-key")), reconciler);
        proc.process(manifest);

        var stored = credStore.resolve("platform", "cloud-anthropic");
        assertThat(stored).containsEntry("api-key", "sk-test-123");
    }

    @Test
    void processRegistersModelsAtPriority8() {
        var model = testModel("custom-model", ModelTier.STANDARD);
        var manifest = new AgentManifest(List.of(model), List.of(), List.of(), Map.of(), List.of(), null, Map.of());

        processor(Map.of()).process(manifest);

        assertThat(registry.lastSourceId).isEqualTo("manifest");
        assertThat(registry.lastPriority).isEqualTo(8);
        assertThat(registry.models).containsKey("custom-model");
    }

    @Test
    void processConvertsAliasToSingleEntryChain() {
        var alias = new AliasDeclaration("FLAGSHIP", List.of("reasoning", "code"), null, "HIGH", 128000, null, "anthropic", null, null);
        var manifest = new AgentManifest(List.of(), List.of(), List.of(), Map.of("reasoning-heavy", alias), List.of(), null, Map.of());

        var result = processor(Map.of()).process(manifest);

        assertThat(result.aliases()).containsKey("reasoning-heavy");
        var chain = result.aliases().get("reasoning-heavy");
        assertThat(chain.entries()).hasSize(1);
        var query = ((ModelChain.ModelChainEntry.Queried) chain.entries().get(0)).query();
        assertThat(query.tier()).isEqualTo(ModelTier.FLAGSHIP);
        assertThat(query.requiredCapabilities()).containsExactlyInAnyOrder("reasoning", "code");
        assertThat(query.maxCostTier()).isEqualTo(CostTier.HIGH);
        assertThat(query.minContextWindow()).isEqualTo(128000);
        assertThat(query.preferVendor()).isEqualTo("anthropic");
    }

    @Test
    void chainAliasProducesModelChain() {
        var entry1 = new ChainEntry(null, "FAST", List.of(), "LOCAL", null, null, null, null, null);
        var entry2 = new ChainEntry(null, "FAST", List.of(), "CLOUD", null, null, null, null, null);
        var alias = new AliasDeclaration(null, List.of(), null, null, null, null, null, null, List.of(entry1, entry2));

        var chain = AgentManifestProcessor.toModelChain(alias);

        assertThat(chain.entries()).hasSize(2);
        var q1 = (ModelChain.ModelChainEntry.Queried) chain.entries().get(0);
        assertThat(q1.query().tier()).isEqualTo(ModelTier.FAST);
        assertThat(q1.query().locality()).isEqualTo(ModelLocality.LOCAL);
        var q2 = (ModelChain.ModelChainEntry.Queried) chain.entries().get(1);
        assertThat(q2.query().locality()).isEqualTo(ModelLocality.CLOUD);
    }

    @Test
    void chainWithNamedEntryProducesNamedChainEntry() {
        var entry = new ChainEntry("claude-opus-5", null, List.of(), null, null, null, null, null, null);
        var alias = new AliasDeclaration(null, List.of(), null, null, null, null, null, null, List.of(entry));

        var chain = AgentManifestProcessor.toModelChain(alias);

        assertThat(chain.entries()).hasSize(1);
        assertThat(chain.entries().get(0)).isInstanceOf(ModelChain.ModelChainEntry.Named.class);
        assertThat(((ModelChain.ModelChainEntry.Named) chain.entries().get(0)).modelRef()).isEqualTo("claude-opus-5");
    }

    @Test
    void chainWithBackendKeyProducesQueryWithBackendKey() {
        var entry = new ChainEntry(null, "FAST", List.of(), null, null, null, null, null, "simulation");
        var alias = new AliasDeclaration(null, List.of(), null, null, null, null, null, null, List.of(entry));

        var chain = AgentManifestProcessor.toModelChain(alias);

        var q = (ModelChain.ModelChainEntry.Queried) chain.entries().get(0);
        assertThat(q.query().backendKey()).isEqualTo("simulation");
    }

    @Test
    void chainAndQueryFieldsMutuallyExclusive() {
        var entry = new ChainEntry(null, "FAST", List.of(), null, null, null, null, null, null);
        var alias = new AliasDeclaration("STANDARD", List.of(), null, null, null, null, null, null, List.of(entry));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> AgentManifestProcessor.toModelChain(alias))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mutually exclusive");
    }

    @Test
    void processReturnsDefaultBackend() {
        var manifest = new AgentManifest(List.of(), List.of(), List.of(), Map.of(), List.of(),
                                         new ManifestDefaults("ollama"), Map.of());
        var result = processor(Map.of()).process(manifest);
        assertThat(result.defaultBackendKey()).isEqualTo("ollama");
    }

    @Test
    void processReturnsNullDefaultWhenNotSet() {
        var manifest = new AgentManifest(List.of(), List.of(), List.of(), Map.of(), List.of(), null, Map.of());
        var result = processor(Map.of()).process(manifest);
        assertThat(result.defaultBackendKey()).isNull();
    }

    @Test
    void processCallsReconcilerForLocalModels() {
        var manifest = new AgentManifest(List.of(), List.of(), List.of(), Map.of(),
                                         List.of(new LocalModelDeclaration("llama-4-scout", "present")), null, Map.of());
        processor(Map.of()).process(manifest);
        assertThat(reconciledModels).containsExactly("llama-4-scout");
    }

    @Test
    void processSkipsLocalModelWithoutEnsurePresent() {
        var manifest = new AgentManifest(List.of(), List.of(), List.of(), Map.of(),
                                         List.of(new LocalModelDeclaration("llama-4-scout", null)), null, Map.of());
        processor(Map.of()).process(manifest);
        assertThat(reconciledModels).isEmpty();
    }

    @Test
    void processHandlesProviderWithNoCredential() {
        var manifest = new AgentManifest(List.of(),
                                         List.of(new ProviderDeclaration("ollama", null, "localhost:11434")),
                                         List.of(), Map.of(), List.of(), null, Map.of());
        processor(Map.of("ollama", List.of())).process(manifest);
        assertThat(credStore.listRefs("platform")).isEmpty();
    }

    @Test
    void processIncludesCredentialNameInProviderProperties() {
        var manifest = new AgentManifest(List.of(),
                                         List.of(new ProviderDeclaration("anthropic", "env:KEY", null, "work", new LinkedHashMap<>())),
                                         List.of(), Map.of(), List.of(), null, Map.of());

        var envResolver = new AgentManifestCredentialResolver(ref -> Map.of()) {
            @Override
            public String resolve(CredentialRef ref) {
                return "sk-test";
            }
        };
        var proc = new AgentManifestProcessor(credStore, registry, envResolver,
                                              Map.of("anthropic", List.of("api-key")), reconciler);
        var result = proc.process(manifest);

        assertThat(result.providers().get("anthropic")).containsEntry("credential-name", "work");
    }

    @Test
    void processOmitsCredentialNameWhenNull() {
        var manifest = new AgentManifest(List.of(),
                                         List.of(new ProviderDeclaration("anthropic", "env:KEY", null)),
                                         List.of(), Map.of(), List.of(), null, Map.of());

        var envResolver = new AgentManifestCredentialResolver(ref -> Map.of()) {
            @Override
            public String resolve(CredentialRef ref) {
                return "sk-test";
            }
        };
        var proc = new AgentManifestProcessor(credStore, registry, envResolver,
                                              Map.of("anthropic", List.of("api-key")), reconciler);
        var result = proc.process(manifest);

        assertThat(result.providers().get("anthropic")).doesNotContainKey("credential-name");
    }


    @Test
    void processPassesPoolsToResult() {
        var pool = new PoolDeclaration("review-pool", "code-reviewer", "claudony",
                                       2, 8, "~/reviews", Map.of("type", "target-tracking"), Map.of());
        var manifest = new AgentManifest(List.of(), List.of(), List.of(), Map.of(), List.of(), null,
                                         Map.of("review-pool", pool));

        var result = processor(Map.of()).process(manifest);
        assertThat(result.pools()).hasSize(1);
        assertThat(result.pools().get(0).name()).isEqualTo("review-pool");
        assertThat(result.pools().get(0).agentId()).isEqualTo("code-reviewer");
    }

    @Test
    void processEmptyPoolsReturnsEmptyList() {
        var manifest = new AgentManifest(List.of(), List.of(), List.of(), Map.of(), List.of(), null, Map.of());
        var result   = processor(Map.of()).process(manifest);
        assertThat(result.pools()).isEmpty();
    }

    private ModelDescriptor testModel(String id, ModelTier tier) {
        return new ModelDescriptor(id, id, "backend", null, "vendor", "fam", id, tier,
                Set.of("text"), 200000, 16384, ModelLocality.CLOUD, CostTier.MEDIUM, "api-key", Map.of());
    }

    static class TestCredentialStore implements LlmCredentialStore {
        private final ConcurrentHashMap<String, Map<String, String>> store = new ConcurrentHashMap<>();

        @Override
        public void store(String tenancyId, String credentialRef, Map<String, String> credentials) {
            store.put(tenancyId + ":" + credentialRef, new HashMap<>(credentials));
        }

        @Override
        public Map<String, String> resolve(String tenancyId, String credentialRef) {
            return store.getOrDefault(tenancyId + ":" + credentialRef, Map.of());
        }

        @Override
        public void delete(String tenancyId, String credentialRef) {
            store.remove(tenancyId + ":" + credentialRef);
        }

        @Override
        public List<String> listRefs(String tenancyId) {
            return store.keySet().stream()
                    .filter(k -> k.startsWith(tenancyId + ":"))
                    .map(k -> k.substring(tenancyId.length() + 1))
                    .toList();
        }
    }

    static class TestModelRegistry implements MutableModelRegistry {
        final LinkedHashMap<String, ModelDescriptor> models = new LinkedHashMap<>();
        String lastSourceId;
        int lastPriority;

        @Override
        public CatalogDelta replaceSource(String sourceId, int priority, List<ModelDescriptor> newModels) {
            this.lastSourceId = sourceId;
            this.lastPriority = priority;
            models.clear();
            for (var m : newModels) models.put(m.id(), m);
            return new CatalogDelta(Set.copyOf(models.keySet()), Set.of(), Set.of());
        }

        @Override
        public Optional<ModelDescriptor> resolveById(String modelId) {
            return Optional.ofNullable(models.get(modelId));
        }

        @Override
        public List<ModelDescriptor> query(ModelQuery query) {
            return List.copyOf(models.values());
        }

        @Override
        public List<ModelDescriptor> all() {
            return List.copyOf(models.values());
        }
    }
}
