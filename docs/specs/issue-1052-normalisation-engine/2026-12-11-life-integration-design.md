# Life Integration — Agent Reflex End-to-End

Parent: casehubio/platform#1052 (Phase 4)
Issue: casehubio/platform#1088
Depends: Phase 4 design (#1087), Phases 1–3 (#1074–#1086) — all landed on main

## 1. Problem

The Phase 4 cross-repo integration design (#1087) defined the Agent Reflex model and specified how IntentNormaliser wires into life, qhorus, and agency. But the design is specification only — no code exists in any consumer repo. This spec covers the end-to-end implementation: platform-side infrastructure (CalibrationStore wiring, trace injection, ToolMapping SPI, ReflexChatModel), qhorus governance detection migration to IntentNormaliser, and life Avatar dispatch unification.

Concretely, the current Avatar dispatch is:

```
User text → LifeAvatarResource → LifeCognitiveAgentService → AgentSession.query() → LLM → MCP tools
```

Every message goes to the LLM. Known commands ("check my balance") cost the same as novel questions ("what should I do about the damp in the bathroom?"). There is no mechanical fast-path, no governance detection on Avatar messages, and no learning loop.

## 2. Target Architecture

After this work, Avatar dispatch becomes:

```
User text → LifeAvatarResource → ReflexDispatcher
  │
  ├─ Step 1: Governance detection (embedded qhorus)
  │   GovernanceActDetector.detect(text, CHANNEL_MESSAGE, sender, channelId)
  │   → Governance act found? → governance pipeline handles it
  │   → No governance act? → continue
  │
  ├─ Step 2: Household intent resolution
  │   IntentNormaliser.resolve(text, namespace) for each configured namespace
  │   → AUTO_EXECUTE + low risk + params complete? → dispatch (Direct or Mediated)
  │   → AUTO_EXECUTE + high risk, or CONFIRM? → present ConfirmationRequired
  │   → ESCALATE / Unresolved / OutOfScope? → continue
  │
  └─ Step 3: LLM fallback
      AgentSession.query(text) → LLM reasons → MCP tools
      → Confirmed resolution? → feed back to learning loop
```

## 3. Platform Changes

### 3.1 CalibrationStore wiring (platform#1108)

`TemplateBackedIntentNormaliser` currently takes static thresholds (0.95, 0.80) at construction time. `InMemoryCalibrationStore` exists and tracks per-namespace precision, but nothing connects them.

**Change:** Add `CalibrationStore` as an optional constructor parameter. When present, `resolve()` calls `calibrationStore.current(namespace)` to get per-resolution thresholds instead of using the static defaults. The existing `@Inject` constructor adds the new parameter; `CalibrationStore` has no `@DefaultBean` today, so add a `NoOpCalibrationStore` in the `intent-normaliser` module that returns `CalibrationState.defaults()`.

```java
@Inject
public TemplateBackedIntentNormaliser(UnifiedTemplateRegistry registry,
                                      CalibrationStore calibrationStore) {
    this(registry, DEFAULT_AMBIGUITY_MARGIN,
         calibrationStore);  // thresholds resolved per-call
}

@Override
public IntentResolution resolve(String text, String namespace) {
    CalibrationState state = calibrationStore.current(namespace);
    // use state.autoThreshold(), state.confirmThreshold() for this resolution
    ...
}
```

### 3.2 ToolMapping SPI (platform-api)

New types in `io.casehub.platform.api.nlp`:

```java
public record ToolMapping(String intentName, String namespace,
                          String toolName, Map<String, String> fieldMappings) {
    public ToolMapping {
        Objects.requireNonNull(intentName);
        Objects.requireNonNull(namespace);
        Objects.requireNonNull(toolName);
        fieldMappings = fieldMappings == null ? Map.of() : Map.copyOf(fieldMappings);
    }

    public Map<String, String> mapFields(Map<String, String> extractedFields) {
        if (fieldMappings.isEmpty()) return extractedFields;
        var mapped = new LinkedHashMap<String, String>();
        for (var entry : extractedFields.entrySet()) {
            String targetKey = fieldMappings.getOrDefault(entry.getKey(), entry.getKey());
            mapped.put(targetKey, entry.getValue());
        }
        return Map.copyOf(mapped);
    }
}

public interface ToolMappingRegistry {
    void register(ToolMapping mapping);
    Optional<ToolMapping> resolve(String intentName, String namespace);
    Set<ToolMapping> allMappings(String namespace);
}
```

`ToolMapping.mapFields()` renames extracted fields to tool parameter names. Unmapped fields pass through with their original key. The registry is keyed by `(intentName, namespace)`.

Default implementation: `InMemoryToolMappingRegistry` in the `intent-normaliser` module, backed by `ConcurrentHashMap`. `@ApplicationScoped`.

### 3.3 Trace injection (platform#1109)

New types in `io.casehub.platform.agent`:

```java
public record TraceRecord(String intentName, String namespace,
                          Map<String, String> parameters,
                          String resultSummary) {
    public TraceRecord {
        Objects.requireNonNull(intentName);
        Objects.requireNonNull(namespace);
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
    }

    public String toCompactForm() {
        return "[reflex: " + intentName + " → " + resultSummary + "]";
    }
}
```

`AgentSession` gains a default method:

```java
default void inject(TraceRecord trace) {
    // no-op default — backends opt in
}
```

Backend implementations that support trace injection store the trace as a synthetic assistant-role message in conversation history. The trace is bounded by the session's normal conversation window management.

### 3.4 ReflexChatModel (intent-normaliser module)

New class in `io.casehub.platform.nlp.intent`:

```java
public class ReflexChatModel implements ChatModel {

    private final ChatModel delegate;
    private final IntentNormaliser normaliser;
    private final ToolMappingRegistry toolMappings;
    private final List<String> namespaces;

    @Override
    public ChatResponse chat(ChatRequest request) {
        String userText = extractUserText(request);
        if (userText == null) return delegate.chat(request);

        for (String ns : namespaces) {
            IntentResolution resolution = normaliser.resolve(userText, ns);
            if (resolution instanceof IntentResolution.Resolved r
                    && r.confidence().band() == ConfidenceBand.AUTO_EXECUTE) {
                Optional<ToolMapping> mapping = toolMappings.resolve(
                        r.intent().name(), ns);
                if (mapping.isPresent()) {
                    return synthesizeToolCall(r, mapping.get());
                }
            }
        }
        return delegate.chat(request);
    }
}
```

`synthesizeToolCall()` constructs a `ChatResponse` containing a `ToolExecutionRequest` with the mapped tool name and parameters — the same structure the LLM would produce. Before synthesizing, it validates that `mapping.toolName()` exists in `request.toolSpecifications()` — if the tool isn't in the request's available tools (e.g., the agent was configured with a subset), the reflex falls through to the delegate. The agent framework executes the tool and feeds the result back to the delegate `ChatModel` for natural-language response formatting.

This is the **Mediated** strategy from D1. The `ReflexChatModel` only handles AUTO_EXECUTE intents — CONFIRM and ESCALATE always pass through to the delegate.

**Composition with AgentSession:** `LifeCognitiveAgentService` currently uses `AgentProvider.openSession()` → `AgentSession.query()`. The `AgentSession` abstraction is at the subprocess/SDK level — it owns the full agent lifecycle (tool execution, multi-turn context). `ReflexChatModel` operates at the `ChatModel` level (LangChain4j). For the Mediated strategy, life refactors to use `ToolUseLoop` (from `agent-react-core`) with `ReflexChatModel` wrapping the real `ChatModel`, instead of `AgentSession`. The `ToolUseLoop` provides the same tool-execute-loop behaviour but at the `ChatModel` level where `ReflexChatModel` can intercept. For the Direct strategy and LLM fallback, `AgentSession` remains unchanged — only Mediated-configured namespaces route through `ToolUseLoop`.

## 4. Qhorus Changes

### 4.1 IntentNormaliser extraction layer (qhorus#564)

New class in `runtime-core`:

```java
public class IntentNormaliserExtractionLayer {

    private final IntentNormaliser normaliser;
    private final GovernanceActCatalogue catalogue;

    public List<DispatchAdvisory> extract(String content, MessageType type,
                                          String sender, String channelId) {
        List<String> namespaces = catalogue.findByApplicableType(type).stream()
                .map(t -> t.namespace())
                .distinct()
                .toList();

        List<DispatchAdvisory> advisories = new ArrayList<>();
        for (String ns : namespaces) {
            IntentResolution resolution = normaliser.resolve(content, ns);
            switch (resolution) {
                case IntentResolution.Resolved r ->
                    advisories.add(toAdvisory(r, ns, type));
                case IntentResolution.Ambiguous a ->
                    advisories.addAll(toAmbiguityAdvisories(a, ns));
                case IntentResolution.Unresolved u -> {}
                case IntentResolution.OutOfScope o -> {}
            }
        }
        return advisories;
    }
}
```

This layer runs alongside `GovernanceActDetector`'s existing `CORPUS_MATCH` during the transition period (design spec §9.1 Stage 1: Additive). The `GovernanceActDetector` gains an optional `IntentNormaliserExtractionLayer` parameter — when present, it runs the layer and merges advisories.

### 4.2 Governance corpus migration (qhorus#565)

The 5 governance corpus namespaces (`governance:task`, `governance:review`, `governance:escalation`, `governance:negotiation`, `governance:implicit`) are registered as `AtomicIntent` entries in `IntentRegistry` with their existing template patterns as variations in `VariationCorpus`.

`GovernanceCorpusBootstrap` gains an `IntentNormaliserBridge` that:
1. Calls `IntentRegistry.register()` for each governance act template
2. Calls `VariationCorpus.register()` for each corpus pattern (the same patterns currently loaded into `InMemoryTemplateRegistry`)
3. Registers `ToolMapping` entries mapping governance intent names to governance act execution (not MCP tools — governance acts go through the qhorus pipeline)

This runs alongside the existing corpus loading during the transition. The `InMemoryTemplateRegistry` patterns and the IntentNormaliser variations are the same data, loaded into both systems.

### 4.3 Governance feedback loop (qhorus#566)

When `GovernanceActDetector` resolves an act via LLM or structured declaration (not via IntentNormaliser), and the governance pipeline confirms it:

1. Construct `IntentResolution.Resolved` from the confirmed act
2. Call `IntentFeedback.confirm(resolved, originalText)`
3. The phrasing enters `VariationCorpus` for future mechanical matching

New class in `runtime-core`: `GovernanceFeedbackAdapter` — takes a confirmed governance act and the original text, looks up the `AtomicIntent` via `IntentRegistry.resolve(actTypeName, namespace)`, constructs a `Resolved`, and calls `IntentFeedback.confirm()`.

### 4.4 Governance session reporting (qhorus#567)

After extraction layer processing, if multiple governance acts were detected in a single message dispatch:

```java
if (confirmedActs.size() >= 2) {
    List<ResolvedStep> steps = confirmedActs.stream()
            .map(act -> new ResolvedStep(act.intent(), originalText, act.extractedFields()))
            .toList();
    sessionReporter.reportSession(namespace, steps, determineMode(confirmedActs));
}
```

`CompositionMode` is `SEQUENTIAL` if acts have ordering dependencies, `UNORDERED` otherwise. Single-act dispatches are not reported (IntentSessionReporter silently ignores sessions with fewer than 2 steps).

## 5. Life Changes

### 5.1 Embedded governance detection

Life wires `GovernanceActDetector` as a CDI-produced POJO with in-memory backing:

```java
@ApplicationScoped
public class LifeGovernanceDetectorProducer {

    @Produces @ApplicationScoped
    GovernanceActDetector governanceDetector(
            IntentNormaliser normaliser,
            IntentRegistry intentRegistry,
            VariationCorpusRegistry corpusRegistry,
            ObjectMapper objectMapper) {

        var registry = new InMemoryTemplateRegistry();
        var textNormaliser = new NormalisationChain(
                new WhitespaceTextNormaliser(),
                new CaseFoldingTextNormaliser());
        GovernanceCorpusBootstrap.loadCorpus(registry, textNormaliser);

        var catalogue = new DefaultGovernanceActCatalogue(BuiltInGovernanceActs.ALL);
        var matchingService = new GovernanceActMatchingService(
                registry, catalogue, textNormaliser);
        var commitmentReader = new NoOpCommitmentReader();

        return new GovernanceActDetector(matchingService, commitmentReader, objectMapper);
    }
}
```

No Kafka, no JPA, no cluster. The `InMemoryTemplateRegistry` holds governance corpus patterns loaded from the YAML files bundled in `casehub-qhorus-api`. `NoOpCommitmentReader` stubs the implicit gap detection (life doesn't track commitments via qhorus yet — that's a future concern).

### 5.2 ReflexDispatcher

New class in `io.casehub.life.app.service`:

```java
@ApplicationScoped
public class ReflexDispatcher {

    private final IntentNormaliser normaliser;
    private final GovernanceActDetector governanceDetector;
    private final ToolMappingRegistry toolMappings;
    private final LifeActionRiskClassifier riskClassifier;
    private final IntentFeedback feedback;
    private final IntentSessionReporter sessionReporter;
    private final List<String> householdNamespaces;

    public ReflexResult dispatch(String text, String principalId, AgentSession session) {

        // Step 1: Governance detection
        // AVATAR_CHANNEL_ID is a synthetic UUID created at startup — GovernanceActDetector
        // requires non-null channelId for implicit gap detection (checkGap).
        List<DispatchAdvisory> advisories = governanceDetector.detect(
                text, MessageType.CHANNEL_MESSAGE, principalId, AVATAR_CHANNEL_ID);
        if (hasGovernanceAct(advisories)) {
            return ReflexResult.governance(advisories);
        }

        // Step 2: Household intent resolution
        for (String ns : householdNamespaces) {
            IntentResolution resolution = normaliser.resolve(text, ns);
            switch (resolution) {
                case IntentResolution.Resolved r -> {
                    return handleResolved(r, ns, text, session);
                }
                case IntentResolution.Ambiguous a -> {
                    return ReflexResult.ambiguous(a.candidates());
                }
                default -> {} // try next namespace
            }
        }

        // Step 3: LLM fallback
        return ReflexResult.fallthrough();
    }

    private ReflexResult handleResolved(IntentResolution.Resolved r, String ns,
                                         String text, AgentSession session) {
        ConfidenceBand band = r.confidence().band();

        if (band == ConfidenceBand.ESCALATE) {
            return ReflexResult.fallthrough();
        }

        boolean highRisk = classifyRisk(r) == RiskLevel.HIGH;
        boolean paramsComplete = hasRequiredParameters(r);

        if (band == ConfidenceBand.AUTO_EXECUTE && !highRisk && paramsComplete) {
            return executeReflex(r, ns, text, session);
        }

        if (band == ConfidenceBand.CONFIRM || highRisk) {
            return ReflexResult.confirmation(r);
        }

        // AUTO_EXECUTE but params incomplete — fall through to LLM
        return ReflexResult.fallthrough();
    }
}
```

`ReflexResult` is a sealed interface:

```java
sealed interface ReflexResult {
    record Executed(Multi<AvatarEvent> events) implements ReflexResult {}
    record Governance(List<DispatchAdvisory> advisories) implements ReflexResult {}
    record Confirmation(IntentResolution.Resolved resolved) implements ReflexResult {}
    record Ambiguous(List<IntentResolution.Resolved> candidates) implements ReflexResult {}
    record Fallthrough() implements ReflexResult {}
}
```

### 5.3 Execution strategies

`executeReflex()` branches on the configured strategy:

**Direct (default):** Looks up the `ToolMapping`, invokes the domain bean directly via a `DirectInvoker` that maps tool names to CDI bean methods, injects a `TraceRecord` into the session, and returns a stream of `AvatarEvent` with the result.

**Mediated:** Delegates to the `AgentSession` backed by `ReflexChatModel`. The ChatModel synthesizes the tool call, the framework executes it, and the LLM formats the response. The `AvatarEvent` stream comes from the normal `AgentEvent` mapping.

Strategy is configured per-namespace via application properties:

```properties
casehub.life.reflex.namespaces=household:finance,household:maintenance,household:calendar
casehub.life.reflex.strategy.household\\:finance=direct
casehub.life.reflex.strategy.household\\:maintenance=mediated
casehub.life.reflex.strategy.household\\:calendar=direct
```

### 5.4 DirectInvoker

New class that maps tool names to domain bean method calls:

```java
@ApplicationScoped
public class DirectInvoker {

    @Inject LifeCaseService caseService;
    @Inject LifeTaskService taskService;
    @Inject DashboardService dashboardService;
    // ... other domain beans

    public Object invoke(String toolName, Map<String, String> params) {
        return switch (toolName) {
            case "get_balance" -> dashboardService.briefing();
            case "make_payment" -> /* payment via domain bean */;
            case "create_life_task" -> taskService.createTask(/* from params */);
            // ...
            default -> throw new IllegalArgumentException(
                    "No direct invoker for tool: " + toolName);
        };
    }
}
```

This is the mapping between MCP tool names (what the LLM would call) and domain bean methods (what the reflex calls directly). To avoid fragility (adding a ToolMapping without an invoker is a runtime error), `LifeHouseholdIntentBootstrap` registers both the `ToolMapping` and a `Function<Map<String,String>, Object>` invoker in `DirectInvoker`'s registry, keeping intent registration and invocation always in sync.

### 5.5 LifeCognitiveAgentService changes

`sendMessage()` calls `ReflexDispatcher` first:

```java
public Multi<AvatarEvent> sendMessage(String principalId, String userMessage) {
    var session = sessions.computeIfAbsent(principalId, this::createSession);
    ReflexResult result = reflexDispatcher.dispatch(userMessage, principalId, session);

    return switch (result) {
        case ReflexResult.Executed e -> e.events();
        case ReflexResult.Confirmation c -> presentConfirmation(c.resolved());
        case ReflexResult.Ambiguous a -> presentAmbiguity(a.candidates());
        case ReflexResult.Governance g -> handleGovernance(g.advisories(), session);
        case ReflexResult.Fallthrough f -> {
            yield session.query(userMessage)
                    .map(AvatarEventMapper::map)
                    .filter(Objects::nonNull);
        }
    };
}
```

`presentConfirmation()` produces a `Multi<AvatarEvent>` containing an `AvatarEvent.ConfirmationRequired` — the existing sealed permit that is currently unmapped. The user's response on the next turn is handled by confirmation flow logic (affirmative → dispatch, modification → LLM, rejection → cancel).

**Confirmation state tracking:** `ReflexDispatcher` maintains a per-principal `Optional<PendingConfirmation>` (the `Resolved` intent awaiting confirmation). When `sendMessage()` is called and a `PendingConfirmation` exists, the dispatcher classifies the user's response before attempting reflex resolution:
- Affirmative ("yes", "correct", "go ahead") → dispatch the pending intent, clear state
- Rejection ("no", "cancel", "never mind") → clear state, acknowledge cancellation
- Modification or anything else → clear state, process as a new message (falls through to the normal 3-step dispatch)

Classification is simple keyword matching, not LLM — the confirmation prompt constrains the response space. The pending state is per-principal, stored in a `ConcurrentHashMap<String, PendingConfirmation>`, and transitions are atomic via `compute()`. Cleared on session close.

### 5.6 Household intent registration

New class `LifeHouseholdIntentBootstrap` registers intents and tool mappings at startup:

```java
@ApplicationScoped
public class LifeHouseholdIntentBootstrap {

    @Inject IntentRegistry intentRegistry;
    @Inject ToolMappingRegistry toolMappingRegistry;

    void onStartup(@Observes StartupEvent event) {
        // household:finance
        register("check-balance", "household:finance", Set.of(),
                 "get_balance", Map.of());
        register("pay-bill", "household:finance", Set.of("billType", "amount"),
                 "make_payment", Map.of("billType", "billType", "amount", "amount"));
        register("transfer-funds", "household:finance",
                 Set.of("amount", "toAccountId"),
                 "create_transfer", Map.of());

        // household:maintenance
        register("book-plumber", "household:maintenance", Set.of("day"),
                 "create_life_task", Map.of("day", "deadline"));
        register("schedule-repair", "household:maintenance", Set.of("repairType"),
                 "create_life_task", Map.of("repairType", "templateRef"));

        // household:calendar
        register("schedule-appointment", "household:calendar",
                 Set.of("date", "description"),
                 "create_calendar_event", Map.of());
        register("cancel-appointment", "household:calendar", Set.of("appointmentId"),
                 "delete_calendar_event", Map.of());
    }

    private void register(String intentName, String namespace, Set<String> params,
                          String toolName, Map<String, String> fieldMappings) {
        intentRegistry.register(new AtomicIntent(intentName, namespace, params));
        toolMappingRegistry.register(
                new ToolMapping(intentName, namespace, toolName, fieldMappings));
    }
}
```

Variation corpus entries are not pre-populated — the mechanical tier starts with zero variation coverage. The learning loop builds coverage from confirmed LLM resolutions over time (design spec §9.2: life starts from zero, unlike governance which has existing corpus patterns).

### 5.7 Risk classifier bridge

`ReflexDispatcher.classifyRisk()` bridges `AtomicIntent` → `HouseholdActionType` → risk level:

```java
private RiskLevel classifyRisk(IntentResolution.Resolved r) {
    Optional<ToolMapping> mapping = toolMappings.resolve(
            r.intent().name(), r.intent().namespace());
    if (mapping.isEmpty()) return RiskLevel.UNKNOWN;

    // Map tool name back to HouseholdActionType
    // e.g., "make_payment" → SPEND_PURCHASE
    Optional<HouseholdActionType> actionType =
            householdActionTypeLookup.get(mapping.get().toolName());
    if (actionType.isEmpty()) return RiskLevel.LOW;

    return switch (actionType.get().gatePolicy()) {
        case ALWAYS -> RiskLevel.HIGH;
        case NEVER -> RiskLevel.LOW;
        case AMOUNT_THRESHOLD -> {
            String amount = r.extractedFields().get("amount");
            yield amount != null ? classifyByAmount(actionType.get(), amount)
                                 : RiskLevel.LOW;
        }
    };
}
```

`householdActionTypeLookup` is a static `Map<String, HouseholdActionType>` mapping tool names to action types, populated alongside the tool mappings in `LifeHouseholdIntentBootstrap`.

### 5.8 Session reporting

After a conversation turn that resolves multiple intents (mechanically or via LLM feedback construction):

```java
if (resolvedSteps.size() >= 2) {
    sessionReporter.reportSession(namespace, resolvedSteps,
            hasOrdering ? CompositionMode.SEQUENTIAL : CompositionMode.UNORDERED);
}
```

Single-intent turns are not reported.

### 5.9 Context staleness

After reflex execution (Direct strategy), `LifeDomainContextProvider.invalidate()` is called. The next LLM-bound query will rebuild the context summary with fresh data. For Mediated strategy, the LLM sees the tool result directly and context is implicitly current.

### 5.10 AvatarEvent mapping

`AvatarEvent.ConfirmationRequired` is now produced for CONFIRM-band intents:

```java
private Multi<AvatarEvent> presentConfirmation(IntentResolution.Resolved r) {
    String description = r.intent().name() + " with " + r.extractedFields();
    Optional<ToolMapping> mapping = toolMappings.resolve(
            r.intent().name(), r.intent().namespace());
    String consequences = mapping.map(m -> "Will call " + m.toolName()).orElse("");

    return Multi.createFrom().item(
            new AvatarEvent.ConfirmationRequired(
                    UUID.randomUUID().toString(), description, consequences));
}
```

`AvatarEvent.ActionCard` is used for Direct strategy results — structured data responses that the UI renders as cards (balance display, task creation confirmation, etc.).

## 6. What Stays Where It Is

| Code | Why it stays |
|------|-------------|
| `TemplateBackedIntentNormaliser` cascade logic | Generic matching — consumers call `resolve()`, cascade is internal |
| `LifeActionRiskClassifier` | Unchanged — still classifies `PlannedAction` via engine pipeline. The reflex bridge (§5.7) is a separate read-only lookup |
| `GovernanceActDetector.detect()` signature | Unchanged — the IntentNormaliser layer is additive, not replacement |
| `HouseholdActionType` enum | Unchanged — reflex bridge reads it, doesn't modify it |
| `AvatarEventMapper` | Unchanged for LLM-originated events — new events come from `ReflexDispatcher` |
| `AgentSession.query()` | Unchanged — LLM fallback path is the same as today |

## 7. Migration Path

### 7.1 Governance (stages from design spec §9.1)

1. **Additive:** IntentNormaliser extraction layer runs alongside `CORPUS_MATCH`. Metrics track agreement rate.
2. **Shadow:** IntentNormaliser is primary. `CORPUS_MATCH` runs in shadow mode.
3. **Removal:** `CORPUS_MATCH` removed. `GovernanceCorpusBootstrap` replaced by intent registration.

This spec implements Stage 1 (Additive). Transition criteria are defined in the Phase 4 design spec §9.1.

### 7.2 Life (stages from design spec §9.2)

1. **Bridge (this spec):** Avatar messages pass through governance detection and household resolution. The reflex executes for AUTO_EXECUTE confidence. Learning loop builds coverage.
2. **Active (future):** Mechanical tier coverage grows. Cost curve drops.

This spec implements the Bridge stage with active execution — not observation-only as originally specified. The gap analysis showed all prerequisites are met: IntentNormaliser is complete (Phases 1–3), confidence calibration exists, collision detection works. Starting with active execution is safe because the confidence thresholds (0.95 for AUTO_EXECUTE) are conservative and the risk classifier provides a second safety gate.

## 8. Not in Scope

- **Agency integration** — tracked as platform#1089 and agency#610
- **Full qhorus governance pipeline in life** — life embeds detection only, not commitment tracking or oversight channels
- **ChatModel wrapper extraction to shared platform module** — `ReflexChatModel` lives in `intent-normaliser` for now. Extraction to a standalone module happens if agency or other consumers need it
- **Governance Stage 2/3 transition** — metrics and shadow mode are future work
- **MCP tool wiring to AgentSession** — gap 9 is a pre-existing issue orthogonal to the reflex. The Direct strategy bypasses the LLM entirely; the Mediated strategy synthesizes tool calls through `ReflexChatModel`

## 9. Implementation Issues

| # | Title | Scale | Complexity | Repo |
|---|-------|-------|------------|------|
| platform#1108 | Wire CalibrationStore into TemplateBackedIntentNormaliser | S | Med | platform |
| platform#1109 | Trace injection — TraceRecord + AgentSession.inject() | S | Med | platform |
| NEW | ToolMapping record + ToolMappingRegistry SPI in platform-api | S | Low | platform |
| NEW | InMemoryToolMappingRegistry in intent-normaliser | S | Low | platform |
| NEW | ReflexChatModel in intent-normaliser | M | Med | platform |
| qhorus#564 | IntentNormaliserExtractionLayer in runtime-core | M | Med | qhorus |
| qhorus#565 | Governance corpus migration to IntentNormaliser intents | S | Med | qhorus |
| qhorus#566 | GovernanceFeedbackAdapter — confirmed acts feed IntentFeedback | S | Med | qhorus |
| qhorus#567 | Governance session reporting | S | Low | qhorus |
| life#157 | ReflexDispatcher + LifeCognitiveAgentService integration | M | High | life |
| life#158 | LifeHouseholdIntentBootstrap — intent + tool mapping registration | M | Med | life |
| life#159 | Life session reporting | S | Low | life |
| NEW | LifeGovernanceDetectorProducer — embedded qhorus detection | S | Med | life |
| NEW | DirectInvoker — domain bean dispatch for Direct strategy | S | Med | life |
| NEW | Confirmation flow — ConfirmationRequired → user response handling | S | Med | life |

**Dependencies:**

```
platform#1108, ToolMapping SPI, TraceRecord (independent, parallel)
  → ReflexChatModel (needs ToolMapping)
  → qhorus#564 (needs IntentNormaliser — already available)
    → qhorus#565, #566, #567 (need extraction layer)
  → life embedded governance (needs qhorus api + runtime-core)
  → life#157 ReflexDispatcher (needs all platform pieces + embedded governance)
    → life#158 intent registration (needs ToolMappingRegistry)
    → life#159 session reporting
    → DirectInvoker, Confirmation flow (need ReflexDispatcher)
```

## References

- D1–D5 in `wksp/specs/issue-1088-life-integration/decisions.md`
- Phase 4 design: `platform/docs/specs/issue-1052-normalisation-engine/2026-12-11-cross-repo-integration-design.md`
- Phase 1–2 design: `platform/docs/specs/issue-1052-normalisation-engine/2026-12-08-intent-normaliser-design.md`
- `IntentNormaliser`, `IntentResolution`, `IntentFeedback`, `IntentRegistry` (platform-api `io.casehub.platform.api.nlp`)
- `TemplateBackedIntentNormaliser`, `InMemoryCalibrationStore` (platform `intent-normaliser` module)
- `GovernanceActDetector`, `GovernanceActMatchingService`, `DefaultGovernanceActCatalogue` (qhorus `runtime-core`)
- `GovernanceCorpusBootstrap`, `GovernanceCorpusRegistryProducer` (qhorus `runtime`)
- `BuiltInGovernanceActs`, `GovernanceActTemplate` (qhorus `api`)
- `LifeAvatarResource`, `LifeCognitiveAgentService`, `AvatarEventMapper` (life `app`)
- `LifeActionRiskClassifier`, `HouseholdActionType` (life `app/routing` and `api`)
- `AgentSession`, `AgentProvider`, `AgentEvent` (platform `agent-api`)
- `ChatModel` (langchain4j-core)
- platform#1052 epic — vision and phase structure
