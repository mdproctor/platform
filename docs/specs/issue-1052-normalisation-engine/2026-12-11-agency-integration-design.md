# Agency Integration — ReflexEvaluator and Transport Adapters

Parent: casehubio/platform#1052 (Phase 4)
Issue: casehubio/platform#1089
Depends: Phase 4 life integration (#1088) — OPEN (code on slot branch, not yet merged to main)

## 1. Problem

The IntentNormaliser pipeline resolves text to intents mechanically. Three #1088 integrations already use it:

- `ReflexChatModel` — ChatModel decorator (platform `intent-normaliser`)
- `ReflexDispatcher` — application-level orchestration (life `app`)
- `IntentNormaliserExtractionLayer` — qhorus governance audit (qhorus `runtime-core`)

The first two are execution-path adapters: they short-circuit the LLM for high-confidence known intents. Both independently iterate namespaces, call `IntentNormaliser.resolve()`, evaluate confidence bands, and check parameter completeness. The resolution logic is identical — only response synthesis differs.

Adding agency integration means a third execution-path adapter. Without a shared abstraction, that's a third copy of the same evaluation logic. The deeper issue: `ReflexChatModel` and `ReflexDispatcher` are transport-coupled. Each new prompt flow needs its own reflex implementation.

The platform has two parallel LLM abstraction layers:

| Layer | Abstraction | Used by |
|-------|------------|---------|
| `AgentProvider` (platform `agent-api`) | Subprocess/native SDK. `invoke()` → `Multi<AgentEvent>` | Speech pipeline, life Avatar, internal agency reasoning |
| `ChatModel` (langchain4j) | Stateless `chat()` → `ChatResponse` | `ToolUseLoop`, `RoutingChatModel`, NLP components |

Agency uses `AgentProvider` exclusively — it has zero langchain4j code references, though `ChatModel` is on its classpath transitively via `agent-api` → `langchain4j-core`. `RouterBeans` CDI-produces both `RoutingAgentProvider` and `RoutingChatModel` from the same backend pool.

`ReflexChatModel` intercepts at the `ChatModel` level. It cannot intercept `AgentProvider.invoke()`. Agency's speech pipeline goes through `AgentProvider` → `AgentBackend` → native SDK. A `ChatModel`-only reflex leaves the `AgentProvider` path uncovered.

## 2. Core Abstraction — ReflexEvaluator

The evaluation logic — resolve text, evaluate confidence, check parameter completeness, return a decision — is transport-agnostic. `ReflexEvaluator` handles this dataflow:

```
Text + namespaces → ReflexEvaluator → ReflexDecision
                                        ├─ Execute(resolved, mapping)
                                        ├─ Confirm(resolved)
                                        ├─ Ambiguous(candidates)
                                        └─ Fallthrough()
```

### 2.1 ReflexEvaluator

New class in `io.casehub.platform.nlp.intent` (`intent-normaliser` module):

```java
public class ReflexEvaluator {

    private final IntentNormaliser normaliser;
    private final ToolMappingRegistry toolMappings;

    public ReflexEvaluator(IntentNormaliser normaliser, ToolMappingRegistry toolMappings) {
        this.normaliser = Objects.requireNonNull(normaliser);
        this.toolMappings = Objects.requireNonNull(toolMappings);
    }

    public ReflexDecision evaluate(String text, List<String> namespaces) {
        for (String ns : namespaces) {
            IntentResolution resolution = normaliser.resolve(text, ns);
            switch (resolution) {
                case IntentResolution.Resolved r -> {
                    if (r.confidence().band() == ConfidenceBand.ESCALATE) continue;
                    Optional<ToolMapping> mapping = toolMappings.resolve(
                            r.intent().name(), ns);
                    if (mapping.isEmpty()) continue;
                    boolean paramsComplete = hasRequiredParameters(r);
                    if (r.confidence().band() == ConfidenceBand.AUTO_EXECUTE
                            && paramsComplete) {
                        return new ReflexDecision.Execute(r, mapping.get());
                    }
                    if (r.confidence().band() == ConfidenceBand.CONFIRM) {
                        return new ReflexDecision.Confirm(r);
                    }
                    // AUTO_EXECUTE but params incomplete — fall through to LLM
                }
                case IntentResolution.Ambiguous a -> {
                    return new ReflexDecision.Ambiguous(a.candidates());
                }
                default -> {} // Unresolved, OutOfScope — try next namespace
            }
        }
        return new ReflexDecision.Fallthrough();
    }

    private boolean hasRequiredParameters(IntentResolution.Resolved r) {
        Set<String> required = r.intent().parameters();
        return required.isEmpty()
                || r.extractedFields().keySet().containsAll(required);
    }
}
```

### 2.2 ReflexDecision

New sealed interface in `io.casehub.platform.nlp.intent`:

```java
public sealed interface ReflexDecision {
    record Execute(IntentResolution.Resolved resolved,
                   ToolMapping mapping) implements ReflexDecision {}
    record Confirm(IntentResolution.Resolved resolved) implements ReflexDecision {}
    record Ambiguous(List<IntentResolution.Resolved> candidates) implements ReflexDecision {}
    record Fallthrough() implements ReflexDecision {}
}
```

- `Execute` — AUTO_EXECUTE confidence + all required parameters present. Consumers may promote to `Confirm` based on their own risk policy.
- `Confirm` — CONFIRM confidence band. Consumer presents for user confirmation.
- `Ambiguous` — multiple candidate resolutions.
- `Fallthrough` — ESCALATE, Unresolved, OutOfScope, or no namespace matched.

Risk classification is a consumer concern. The evaluator returns the mechanical decision; consumers overlay policy (life promotes high-risk `Execute` to `Confirm` via `ReflexDispatcher.isHighRisk()`, which checks `HouseholdActionType.gatePolicy()`).

Parameter completeness is checked before the decision is returned. AUTO_EXECUTE with incomplete params produces `Fallthrough`, not `Confirm` — confirming an action with incomplete parameters is meaningless; the user should be routed to the LLM to gather missing parameters first.

## 3. AgentEvent.ReflexResolved

New 7th variant of the `AgentEvent` sealed interface in `agent-api`:

```java
public sealed interface AgentEvent permits
        AgentEvent.TextDelta,
        AgentEvent.ThinkingDelta,
        AgentEvent.ToolCallDelta,
        AgentEvent.ToolCallComplete,
        AgentEvent.ToolResult,
        AgentEvent.InvocationComplete,
        AgentEvent.ReflexResolved {

    record ReflexResolved(
            String toolName,
            String arguments,
            String namespace,
            String intentName,
            double score) implements AgentEvent {
        public ReflexResolved {
            Objects.requireNonNull(toolName, "toolName");
            Objects.requireNonNull(arguments, "arguments");
            Objects.requireNonNull(namespace, "namespace");
            Objects.requireNonNull(intentName, "intentName");
        }
    }

    // ... existing variants unchanged
}
```

Reflex-resolved calls are semantically different from LLM-resolved calls:

| Aspect | LLM (ToolCallComplete) | Reflex (ReflexResolved) |
|--------|----------------------|----------------------|
| Provenance | Model-generated | Template-matched |
| Token cost | Input + output tokens | Zero |
| Latency | API round-trip | Sub-millisecond |
| Confidence | Implicit (model chose it) | Explicit (`score` from IntentNormaliser) |

Consumers need to distinguish them for audit trails (`MessageLedgerEntry`), token counting (budget tracking), rate limiting (reflex shouldn't consume quota), and telemetry (mechanical vs LLM resolution ratio drives the learning loop).

The sealed interface forces every `AgentEvent` consumer to handle `ReflexResolved` explicitly. Consumers that don't care about provenance add it alongside `ToolCallComplete` in a default branch.

## 4. Transport Adapters

### 4.1 ReflexChatModel (refactored)

Already exists in `intent-normaliser`. Refactored from inline resolution logic to delegate to `ReflexEvaluator`:

```java
public class ReflexChatModel implements ChatModel {

    private final ChatModel delegate;
    private final ReflexEvaluator evaluator;
    private final List<String> namespaces;

    @Override
    public ChatResponse doChat(ChatRequest request) {
        String userText = extractUserText(request);
        if (userText == null) return delegate.doChat(request);

        ReflexDecision decision = evaluator.evaluate(userText, namespaces);
        return switch (decision) {
            case ReflexDecision.Execute e -> synthesizeToolCall(e, request);
            case ReflexDecision.Confirm c -> delegate.doChat(request);
            case ReflexDecision.Ambiguous a -> delegate.doChat(request);
            case ReflexDecision.Fallthrough f -> delegate.doChat(request);
        };
    }
}
```

`ReflexChatModel` only handles `Execute` — it can't present confirmation UX (ChatModel is stateless). Confirm, Ambiguous, and Fallthrough all delegate. Behavioral parity with #1088.

`synthesizeToolCall()` is unchanged — constructs a `ChatResponse` with a `ToolExecutionRequest` using the mapped tool name and parameters. Before synthesizing, validates that `mapping.toolName()` exists in `request.toolSpecifications()`.

### 4.2 ReflexAgentProvider (new)

New class in `io.casehub.platform.agent.reflex` (`agent-reflex` module). CDI decorator for `AgentProvider`.

The decorator resolves AND executes when a `ToolExecutor` is available. `ToolExecutor` already exists in `agent-react-core` (`io.casehub.platform.agent.react.ToolExecutor`) — the same `@FunctionalInterface` that `ToolUseLoop` uses to execute tools in the `ChatModel` path:

```java
@FunctionalInterface
public interface ToolExecutor {
    String execute(String name, String argumentsJson);
}
```

Consumers provide `ToolExecutor` implementations via CDI. Agency provides one backed by its MCP tool infrastructure. Life could provide one wrapping `DirectInvoker`. When no executor is available, Execute decisions delegate to the LLM — the decorator is transparent for execution.

```java
@Decorator
@Priority(1500)
public class ReflexAgentProvider implements AgentProvider {

    @Inject @Delegate @Any AgentProvider delegate;
    @Inject ReflexEvaluator evaluator;
    @Inject ReflexConfig config;
    @Inject Instance<ToolExecutor> toolExecutor;

    @Override
    public Multi<AgentEvent> invoke(AgentSessionConfig sessionConfig) {
        String userText = sessionConfig.userPrompt();
        if (userText == null || userText.isBlank()) return delegate.invoke(sessionConfig);
        if (config.namespaces().isEmpty()) return delegate.invoke(sessionConfig);

        ReflexDecision decision = evaluator.evaluate(userText, config.namespaces());
        return switch (decision) {
            case ReflexDecision.Execute e -> {
                if (toolExecutor.isResolvable()) {
                    yield Multi.createFrom().deferred(
                            () -> synthesizeExecutedReflexEvents(e));
                }
                yield delegate.invoke(sessionConfig);
            }
            case ReflexDecision.Fallthrough f -> delegate.invoke(sessionConfig);
            case ReflexDecision.Confirm c -> delegate.invoke(sessionConfig);
            case ReflexDecision.Ambiguous a -> delegate.invoke(sessionConfig);
        };
    }

    @Override
    public AgentSession openSession(AgentSessionInit init) {
        return new ReflexAgentSession(
                delegate.openSession(init), evaluator, config.namespaces(),
                toolExecutor.isResolvable() ? toolExecutor.get() : null);
    }

    private Multi<AgentEvent> synthesizeExecutedReflexEvents(ReflexDecision.Execute e) {
        long start = System.nanoTime();
        String argsJson = toJson(e.mapping().mapFields(e.resolved().extractedFields()));
        String toolResult = toolExecutor.get().execute(e.mapping().toolName(), argsJson);
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        return Multi.createFrom().items(
                new AgentEvent.TextDelta(toolResult),
                new AgentEvent.ReflexResolved(
                        e.mapping().toolName(), argsJson,
                        e.resolved().intent().namespace(),
                        e.resolved().intent().name(),
                        e.resolved().confidence().score()),
                new AgentEvent.InvocationComplete(
                        0, 0, 0, 0, 0, 0.0,
                        durationMs, 0, null, 1, false, "reflex", "default"));
    }
}
```

**Two execution modes:**

| Mode | ToolExecutor | Execute path | TextDelta content | LLM cost |
|------|-------------|--------------|-------------------|----------|
| Full reflex | Available | Resolve + execute | Tool result (e.g., "Your balance is $4,230") | Zero |
| Transparent | Unavailable | Delegate to LLM | LLM-generated response | Full |

In full reflex mode, the decorator resolves, executes the tool, and emits the result — the speech pipeline and `invokeBlocking()` receive a human-readable tool result. In transparent mode, the decorator recognises the intent but can't execute — it delegates to the LLM backend unchanged. The evaluator's work is redundant but the system functions correctly. Full reflex mode is the target for agency#610.

`ReflexAgentSession` wraps the delegate session. Each `query()` call runs the evaluator before delegating. After reflex execution, a `TraceRecord` is injected into the delegate session's conversation history so that subsequent LLM-delegated turns have context about reflex-resolved turns:

```java
class ReflexAgentSession implements AgentSession {

    private final AgentSession delegate;
    private final ReflexEvaluator evaluator;
    private final List<String> namespaces;
    private final ToolExecutor toolExecutor; // nullable

    @Override
    public Multi<AgentEvent> query(String prompt) {
        ReflexDecision decision = evaluator.evaluate(prompt, namespaces);
        return switch (decision) {
            case ReflexDecision.Execute e -> {
                if (toolExecutor != null) {
                    yield Multi.createFrom().deferred(
                            () -> executeAndTrace(e));
                }
                yield delegate.query(prompt);
            }
            case ReflexDecision.Fallthrough f -> delegate.query(prompt);
            case ReflexDecision.Confirm c -> delegate.query(prompt);
            case ReflexDecision.Ambiguous a -> delegate.query(prompt);
        };
    }

    private Multi<AgentEvent> executeAndTrace(ReflexDecision.Execute e) {
        String argsJson = toJson(e.mapping().mapFields(e.resolved().extractedFields()));
        long start = System.nanoTime();
        String toolResult = toolExecutor.execute(e.mapping().toolName(), argsJson);
        long durationMs = (System.nanoTime() - start) / 1_000_000;

        delegate.inject(new TraceRecord(
                e.resolved().intent().name(),
                e.resolved().intent().namespace(),
                e.resolved().extractedFields(),
                toolResult));

        return Multi.createFrom().items(
                new AgentEvent.TextDelta(toolResult),
                new AgentEvent.ReflexResolved(
                        e.mapping().toolName(), argsJson,
                        e.resolved().intent().namespace(),
                        e.resolved().intent().name(),
                        e.resolved().confidence().score()),
                new AgentEvent.InvocationComplete(
                        0, 0, 0, 0, 0, 0.0,
                        durationMs, 0, null, 1, false, "reflex", "default"));
    }

    @Override
    public void close(Duration maxWait) { delegate.close(maxWait); }

    @Override
    public Uni<Void> interrupt() { return delegate.interrupt(); }

    @Override
    public void clear() { delegate.clear(); }

    @Override
    public void inject(TraceRecord trace) { delegate.inject(trace); }
}
```

The trace injection ensures multi-turn context continuity. Turn 1 "check my balance" (reflex → `{balance: 4230}`) is injected into the delegate session. Turn 2 "transfer half to savings" (LLM-delegated) sees the trace `[reflex: check-balance → {balance: 4230}]` in conversation history and can reference the balance.

Trace injection does not apply to `ReflexAgentProvider.invoke()` — single-turn invocations have no session to inject into.

### 4.3 Life ReflexDispatcher (refactored)

Refactored to delegate household resolution to `ReflexEvaluator`. Keeps its composition role (governance → household → LLM). Signature is unchanged from #1088 — `dispatch(String text, String principalId)`:

```java
public ReflexResult dispatch(String text, String principalId) {

    // Step 1: Governance detection (unchanged)
    List<DispatchAdvisory> advisories = governanceDetector.detect(
            text, MessageType.COMMAND, principalId, AVATAR_CHANNEL_ID);
    if (hasGovernanceAct(advisories)) {
        return ReflexResult.governance(advisories);
    }

    // Step 2: Household intent resolution (delegated to evaluator)
    ReflexDecision decision = evaluator.evaluate(text, householdNamespaces);
    return switch (decision) {
        case ReflexDecision.Execute e -> {
            // Consumer-specific: risk classification overlay via isHighRisk()
            if (isHighRisk(e.mapping().toolName(), e.resolved().extractedFields())) {
                yield ReflexResult.confirmation(e.resolved());
            }
            yield executeReflex(e.resolved(), e.mapping(), text);
        }
        case ReflexDecision.Confirm c -> ReflexResult.confirmation(c.resolved());
        case ReflexDecision.Ambiguous a -> ReflexResult.ambiguous(a.candidates());
        case ReflexDecision.Fallthrough f -> ReflexResult.fallthrough();
    };
}
```

Semantic correction from #1088: parameter completeness is checked in the evaluator (before risk classification). AUTO_EXECUTE with incomplete params produces `Fallthrough` from the evaluator — the user is routed to the LLM to gather missing parameters, not presented a confirmation for an incomplete action.

Risk classification uses the dispatcher's existing `isHighRisk()` method, which reads from the `HouseholdActionType` risk map and checks `gatePolicy()` — the same mechanism as #1088. `LifeActionRiskClassifier` is a separate concern: it classifies `PlannedAction` via the engine pipeline for the execution oversight system, not for reflex dispatch.

## 5. Agency Integration

### 5.1 Namespace configuration

Application config property:

```properties
casehub.agency.reflex.namespaces=household:finance,household:maintenance,household:calendar
```

Empty or absent means no reflex — pure LLM mode. Backward compatible.

Agency's namespace set is deployment-specific — it varies by agency instance and tenant configuration. Config-driven is the right choice for this variability. Per-agent YAML config (`intent-namespaces` on agent definitions) is the natural evolution when different agents need different namespace sets; not needed until there's a concrete use case.

### 5.2 CDI wiring and decorator chain

`ReflexAgentProvider` is a CDI `@Decorator` for `AgentProvider`, following the established pattern used by `GatedAgentProvider` and the guardrail decorators. The `@DefaultBean` producer approach doesn't work: `RouterBeans.routingAgentProvider()` produces `RoutingAgentProvider` without `@DefaultBean`, so it always wins over any `@DefaultBean` alternative at `AgentProvider` injection points.

The decorator chain, ordered by `@Priority` (lowest = called first per CDI 4.0 §8.3):

| Priority | Decorator | Concern |
|----------|-----------|---------|
| 1400 | `InputGuardrailDecorator` | Content safety — validates user input regardless of resolution method |
| 1500 | `ReflexAgentProvider` | Mechanical resolution — short-circuits LLM for high-confidence known intents |
| 1600 | `OutputGuardrailDecorator` | Output validation — only runs when the LLM produced output |
| 2000 | `GatedAgentProvider` | Rate limiting / concurrency gate — only runs when LLM resources are consumed |

Reflex-resolved calls pass through input guardrails (content policy applies regardless of resolution method) but short-circuit before output guardrails and gating (no LLM output to validate, no LLM resources consumed).

When no reflex namespaces are configured, the decorator is a pass-through — all calls delegate to the next decorator in the chain. The decorator checks the namespace list at construction time; an empty list means pure delegation.

```java
@Decorator
@Priority(1500)
public class ReflexAgentProvider implements AgentProvider {
    @Inject @Delegate @Any AgentProvider delegate;
    @Inject ReflexEvaluator evaluator;
    @Inject ReflexConfig config;
    // namespaces from config — empty means pass-through
}
```

`ReflexEvaluator` is produced as `@ApplicationScoped`:

```java
@Produces @ApplicationScoped
public ReflexEvaluator reflexEvaluator(IntentNormaliser normaliser,
                                       ToolMappingRegistry toolMappings) {
    return new ReflexEvaluator(normaliser, toolMappings);
}
```

### 5.3 Speech pipeline integration

`SpeechWebSocket` injects `Instance<AgentProvider>`. When `ReflexAgentProvider` is active, it decorates the resolved provider. The speech pipeline gets reflex capability with zero code changes to `SpeechWebSocket` or the response generator lambdas.

When a `ToolExecutor` is available (the target configuration for agency#610), the decorator executes the tool and emits the result as `TextDelta`. The speech pipeline's response generator lambdas filter for `TextDelta` events — the tool result flows through the normal TTS segmentation and synthesis pipeline. `ReflexResolved` is silently filtered out by the existing `.filter(e -> e instanceof AgentEvent.TextDelta)` chain, which is correct — it carries metadata for telemetry consumers, not user-facing text.

The `invokeBlocking()` default method on `AgentProvider` similarly collects `TextDelta` events to build a text response. The `TextDelta` containing the tool result ensures `invokeBlocking()` returns a meaningful text string for reflex-resolved calls.

Agency#610 must include a `ToolExecutor` CDI bean backed by agency's MCP tool infrastructure — without it, the decorator delegates to the LLM and reflex provides no cost savings.

### 5.4 DecisionScope composition

`DecisionScope` (STIMULUS_DRIVEN / TASK_ADAPTATION / FULL_AUTONOMY) from the cross-repo design spec (#1087 §6.2) is orthogonal to `ConfidenceBand`. `DecisionScope` constrains what the agent is *allowed* to do; `ConfidenceBand` determines how *confident* the system is about what was *asked*. Both gates must pass for execution:

| ConfidenceBand | DecisionScope | Result |
|---------------|--------------|--------|
| AUTO_EXECUTE | FULL_AUTONOMY | Execute directly |
| AUTO_EXECUTE | STIMULUS_DRIVEN | Escalate to supervisor |
| CONFIRM | TASK_ADAPTATION | Present to user, execute within task scope if confirmed |
| ESCALATE | Any | Full LLM reasoning |

DecisionScope is an agency concern (`DecisionScopeSpec` / `DecisionScopeModel` in agency-core). The platform-level `ReflexAgentProvider` decorator does not access DecisionScope — it evaluates confidence and short-circuits on Execute. The DecisionScope check is a consumer-level policy overlay applied by agency's TurnExecutor or speech pipeline code that calls `agentProvider.invoke()`.

Agency integration for DecisionScope composition is tracked as a separate implementation issue (see §9) since it requires agency-specific CDI wiring that is independent of the evaluator and transport adapter work in this spec. Agency#610 deliverable (3) is delivered by that follow-on issue, not this spec.

## 6. What Changes Where

| Repo | Module | Change | Type |
|------|--------|--------|------|
| platform | `agent-api` | Add `AgentEvent.ReflexResolved` to sealed interface | New variant |
| platform | `intent-normaliser` | Extract `ReflexEvaluator` + `ReflexDecision` | New classes |
| platform | `intent-normaliser` | Refactor `ReflexChatModel` to use `ReflexEvaluator` | Refactor |
| platform | `agent-reflex` (new) | `ReflexAgentProvider` decorator + `ReflexAgentSession` (depends on `agent-api`, `intent-normaliser`, `agent-react-core`) | New module |
| life | `app` | Refactor `ReflexDispatcher` to use `ReflexEvaluator` | Refactor |
| agency | `speech-ws` | Namespace configuration + `ToolExecutor` CDI bean for MCP tool execution | Config + new bean |

## 7. What Stays Where It Is

| Code | Why it stays |
|------|-------------|
| `IntentNormaliserExtractionLayer` (qhorus) | Governance audit mechanism — converts ANY resolved match to advisory regardless of confidence band. Different concern from execution short-circuit |
| `ChannelAgentDispatcher` (agency) | Predicate-based handler routing on `AgentTask`, not intent resolution on user text |
| `LifeActionRiskClassifier` (life) | Engine pipeline risk classifier for `PlannedAction` — different concern from reflex dispatch risk. Reflex dispatch uses `ReflexDispatcher.isHighRisk()` which reads from `HouseholdActionType.gatePolicy()` directly |
| `ToolMappingRegistry` / `ToolMapping` (platform) | Unchanged — evaluator reads from it |
| `IntentNormaliser` / `TemplateBackedIntentNormaliser` (platform) | Unchanged — evaluator calls `resolve()`, cascade is internal |
| `GovernanceActDetector` (qhorus) | Unchanged — life's ReflexDispatcher calls it before the evaluator |
| `LifeHouseholdIntentBootstrap` (life) | Unchanged — registers intents and tool mappings at startup |
| `DirectInvoker` (life) | Unchanged — life's executeReflex() calls it after the evaluator decides Execute |
| `TraceRecord` / `AgentSession.inject()` (platform) | Unchanged — `ReflexAgentSession` calls `delegate.inject()` after reflex execution to maintain multi-turn context. Life's `ReflexDispatcher` handles trace injection at its own level |

## 8. Not in Scope

- **DecisionScope composition implementation** — the composition matrix is defined in §5.4 and cross-repo spec #1087 §6.2. Implementation is a consumer-level policy check in agency — tracked as a follow-on issue (see §9).
- **Per-agent namespace configuration** — application-level config property is sufficient. Per-agent YAML config is the natural evolution.
- **ChatModel wrapper for speech pipeline** — `ReflexAgentProvider` intercepts at the `AgentProvider` level, so the speech pipeline doesn't need to switch to `ChatModel`.
- **Governance Stage 2/3 transition** — metrics and shadow mode for INEL are future work.
- **Learning loop feedback from agency** — when agency's reflex handles a request mechanically, feeding the confirmed resolution back to `IntentFeedback.confirm()` is a follow-on concern.
- **IntentNormaliserExtractionLayer refactoring** — INEL is a governance audit mechanism, not an execution short-circuit; the shared evaluator does not apply.
- **Evaluator context enrichment for Confirm/Ambiguous** — when the evaluator returns Confirm or Ambiguous, the resolution context could be injected as enriched LLM context to reduce interpretation tokens. Not included because the LLM handles these cases conversationally and the cost savings are minimal.
- **Template-registry keyword filter replacement** — Phase 4 epic (#1052) item. Tracked as platform#NEW (to be filed before implementation begins).
- **Retire duplicated implementations** — Phase 4 epic (#1052) item. Tracked as platform#NEW (to be filed before implementation begins).

## 9. Implementation Issues

| # | Title | Scale | Complexity | Repo |
|---|-------|-------|------------|------|
| NEW | ReflexEvaluator + ReflexDecision in intent-normaliser | S | Low | platform |
| NEW | AgentEvent.ReflexResolved sealed variant | S | Low | platform |
| NEW | Refactor ReflexChatModel to use ReflexEvaluator | S | Low | platform |
| NEW | agent-reflex module — ReflexAgentProvider decorator + ReflexAgentSession | S | Med | platform |
| NEW | Refactor life ReflexDispatcher to use ReflexEvaluator | S | Low | life |
| agency#610 | Namespace config + `ToolExecutor` CDI bean for MCP tool execution | S | Med | agency |
| NEW | DecisionScope composition for reflex — agency#610 deliverable (3) | S | Med | agency |
| NEW | File issues for deferred Phase 4 epic items (template-registry filter, retire duplication) | XS | Low | platform |

**Dependency order:**

```
ReflexEvaluator + ReflexDecision (platform)
  → AgentEvent.ReflexResolved (platform — independent but needed by agent-reflex)
  → Refactor ReflexChatModel (platform — needs evaluator)
  → agent-reflex module (platform — needs evaluator + ReflexResolved + agent-api)
  → Refactor ReflexDispatcher (life — needs evaluator)
  → agency#610 namespace config (agency — needs agent-reflex)
  → DecisionScope composition (agency — needs agent-reflex, independent of agency#610)
```

Platform changes are independent of life and agency — they land first. Life refactoring and agency wiring are independent of each other. DecisionScope composition is independent of the core evaluator work and can proceed in parallel once agent-reflex exists.

Note: #1088 is OPEN. Platform issues that touch `ReflexChatModel` or reference `intent-normaliser` classes from #1088 are blocked until #1088 merges. `agent-reflex` module and `AgentEvent.ReflexResolved` have no #1088 dependency and can proceed immediately.

## References

- D1–D7 in `wksp/specs/issue-1089-agency-integration/decisions.md`
- Phase 4 design: `platform/docs/specs/issue-1052-normalisation-engine/2026-12-11-cross-repo-integration-design.md`
- Life integration design: `platform/docs/specs/issue-1052-normalisation-engine/2026-12-11-life-integration-design.md`
- Phase 1–2 design: `platform/docs/specs/issue-1052-normalisation-engine/2026-12-08-intent-normaliser-design.md`
- `IntentNormaliser`, `IntentResolution`, `ConfidenceBand` (platform-api `io.casehub.platform.api.nlp`)
- `TemplateBackedIntentNormaliser`, `ReflexChatModel` (platform `intent-normaliser` module)
- `ToolMapping`, `ToolMappingRegistry` (platform-api `io.casehub.platform.api.nlp`)
- `AgentProvider`, `AgentSession`, `AgentEvent` (platform `agent-api`)
- `RoutingAgentProvider` (platform `agent-router-core`)
- `RouterBeans` (platform `agent-router`)
- `ToolExecutor`, `ToolUseLoop` (platform `agent-react-core`)
- `GatedAgentProvider` (platform `agent-gate`)
- `InputGuardrailDecorator`, `OutputGuardrailDecorator` (platform `guardrail`)
- `DecisionScopeSpec`, `DecisionScopeModel` (agency `agency-core`)
- `ReflexDispatcher`, `ReflexResult` (life `app`)
- `LifeActionRiskClassifier` (life `app`)
- `SpeechWebSocket`, `SpeechSession`, `TurnExecutor` (agency `speech-ws`)
- `ChannelAgentDispatcher`, `ChannelAgentHandler` (agency `agency-core`)
- `IntentNormaliserExtractionLayer` (qhorus `runtime-core`)
- platform#1052 epic — vision and phase structure
