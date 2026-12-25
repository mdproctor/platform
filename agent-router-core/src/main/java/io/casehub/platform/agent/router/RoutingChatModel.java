package io.casehub.platform.agent.router;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.casehub.platform.api.model.ModelAvailabilityFilter;
import io.casehub.platform.api.model.ModelChain;
import io.casehub.platform.api.model.ModelDescriptor;
import io.casehub.platform.api.model.ModelQuery;
import io.casehub.platform.api.model.ModelRef;
import io.casehub.platform.api.model.ModelRegistry;
import io.casehub.platform.api.model.ModelTier;
import org.jboss.logging.Logger;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class RoutingChatModel implements ChatModel {

    private static final Logger LOG = Logger.getLogger(RoutingChatModel.class);

    private final Map<String, ChatModel>  backends;
    private final ModelRegistry           modelRegistry;
    private final String                  defaultBackendKey;
    private final String                  defaultModel;
    private final Map<String, ModelChain> aliases;
    private final ModelAvailabilityFilter availabilityFilter;

    public RoutingChatModel(Map<String, ChatModel> backends, ModelRegistry modelRegistry,
                            String defaultBackendKey, String defaultModel) {
        this(backends, modelRegistry, defaultBackendKey, defaultModel, Map.of(), null);
    }

    public RoutingChatModel(Map<String, ChatModel> backends, ModelRegistry modelRegistry,
                            String defaultBackendKey, String defaultModel,
                            Map<String, ModelChain> aliases,
                            ModelAvailabilityFilter availabilityFilter) {
        this.backends           = Map.copyOf(backends);
        this.modelRegistry      = Objects.requireNonNull(modelRegistry, "modelRegistry");
        this.defaultBackendKey  = defaultBackendKey;
        this.defaultModel       = defaultModel;
        this.aliases            = aliases != null ? Map.copyOf(aliases) : Map.of();
        this.availabilityFilter = availabilityFilter != null ? availabilityFilter : ModelAvailabilityFilter.ALWAYS_AVAILABLE;
        LOG.infof("ChatModel router initialized with %d backends, default=%s, aliases=%d",
                  this.backends.size(), defaultBackendKey, this.aliases.size());
    }

    private record ResolvedRoute(ChatModel backend, String backendKey, String apiModelId) {}

    @Override
    public ChatResponse chat(ChatRequest request) {
        String modelName = request.parameters() != null && request.parameters().modelName() != null
                           ? request.parameters().modelName()
                           : defaultModel;

        if (modelName != null && aliases.containsKey(modelName)) {
            return chatWithChain(request, aliases.get(modelName));
        }

        ResolvedRoute route = resolve(modelName);
        return routeChat(request, route);
    }

    private ChatResponse chatWithChain(ChatRequest request, ModelChain chain) {
        java.util.List<ModelChain.ModelChainEntry> attempted = new java.util.ArrayList<>();
        RuntimeException                           lastError = null;

        for (var entry : chain.entries()) {
            attempted.add(entry);
            try {
                ResolvedRoute route = switch (entry) {
                    case ModelChain.ModelChainEntry.Named n -> resolve(n.modelRef(), false);
                    case ModelChain.ModelChainEntry.Queried q -> resolveQuery(q.query());
                };

                if (route.apiModelId() != null) {
                    var descriptor = modelRegistry.resolveById(route.apiModelId());
                    if (descriptor.isPresent() && !availabilityFilter.isAvailable(descriptor.get())) {
                        LOG.debugf("Chain entry %s resolved but unavailable, trying next", entry);
                        continue;
                    }
                }

                LOG.infof("Chain resolved to %s after %d attempt(s)",
                          route.apiModelId(), attempted.size());
                return routeChat(request, route);
            } catch (IllegalArgumentException e) {
                LOG.debugf("Chain entry %s failed resolution: %s", entry, e.getMessage());
                lastError = e;
            } catch (RuntimeException e) {
                if (isRetryable(e)) {
                    LOG.debugf("Chain entry %s failed with retryable error: %s", entry, e.getMessage());
                    lastError = e;
                } else {
                    throw e;
                }
            }
        }

        var ex = new ModelChainExhaustedException(chain, attempted);
        if (lastError != null) ex.initCause(lastError);
        throw ex;
    }

    private ChatResponse routeChat(ChatRequest request, ResolvedRoute route) {
        if (route.apiModelId() != null) {
            var modelOverride = dev.langchain4j.model.chat.request.ChatRequestParameters.builder()
                                                                                        .modelName(route.apiModelId()).build();
            var mergedParams = request.parameters() != null
                               ? request.parameters().overrideWith(modelOverride)
                               : modelOverride;
            var rewritten = ChatRequest.builder()
                                       .messages(request.messages())
                                       .parameters(mergedParams)
                                       .build();
            return route.backend().chat(rewritten);
        }
        return route.backend().chat(request);
    }

    private boolean isRetryable(Throwable t) {
        return t instanceof io.casehub.platform.agent.AgentRateLimitException
               || t instanceof java.net.ConnectException;
    }

    private ResolvedRoute resolve(String model) {return resolve(model, true);}

    private ResolvedRoute resolve(String model, boolean allowDefaultFallback) {
        if (model == null) {
            ChatModel backend = backends.get(defaultBackendKey);
            if (backend == null) {
                throw new IllegalStateException("No default backend configured: " + defaultBackendKey);
            }
            return new ResolvedRoute(backend, defaultBackendKey, null);
        }

        if (ModelRef.isTierRef(model)) {
            return resolveTier(ModelRef.parseTier(model));
        }

        Optional<ModelDescriptor> descriptor = modelRegistry.resolveById(model);
        if (descriptor.isPresent()) {
            var       d       = descriptor.get();
            ChatModel backend = backends.get(d.backendKey());
            if (backend != null) {
                return new ResolvedRoute(backend, d.backendKey(), d.apiModelId());
            }
            LOG.warnf("No ChatModel backend for key '%s' (model '%s')", d.backendKey(), model);
        }

        ChatModel backend = backends.get(model);
        if (backend != null) {
            return new ResolvedRoute(backend, model, null);
        }

        if (allowDefaultFallback) {
            ChatModel defaultBackend = backends.get(defaultBackendKey);
            if (defaultBackend != null) {
                LOG.warnf("No specific mapping for model '%s' — falling back to default backend '%s'",
                          model, defaultBackendKey);
                return new ResolvedRoute(defaultBackend, defaultBackendKey, model);
            }
        }

        throw new IllegalArgumentException("No model or backend for: " + model);
    }

    private ResolvedRoute resolveQuery(ModelQuery query) {
        var candidates = modelRegistry.query(query);
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("No model matching query " + query);
        }

        var preferred = candidates.stream()
                                  .filter(d -> d.backendKey().equals(defaultBackendKey))
                                  .toList();

        ModelDescriptor selected;
        if (!preferred.isEmpty()) {
            selected = preferred.get(0);
        } else if (query.preferVendor() != null) {
            selected = candidates.stream()
                                 .filter(d -> d.vendor().equals(query.preferVendor()))
                                 .findFirst()
                                 .orElse(candidates.get(0));
        } else {
            selected = candidates.get(0);
        }

        ChatModel backend = backends.get(selected.backendKey());
        if (backend == null) {
            throw new IllegalStateException("Model '" + selected.id() + "' resolved to backend "
                                            + selected.backendKey() + ", but no backend with that key is registered");
        }

        return new ResolvedRoute(backend, selected.backendKey(), selected.apiModelId());
    }

    private ResolvedRoute resolveTier(ModelTier tier) {
        return resolveQuery(ModelQuery.builder().tier(tier).build());
    }
}
