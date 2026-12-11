# Cross-Repo IntentNormaliser Integration — Agent Reflex

Parent: casehubio/platform#1052 (Phase 4)
Depends: Phases 1–2 (#1074–#1082), Phase 3 (#1083–#1086) — all landed on main

## 1. Problem

The IntentNormaliser pipeline resolves natural language text to structured intents with confidence bands. Phases 1–3 built the resolution engine, the learning loop, and composition promotion — all within platform. But no consumer repo uses IntentNormaliser yet. User text in life goes straight to an LLM. Governance act detection in qhorus uses a separate InMemoryTemplateRegistry. Agent dispatch in agency is entirely LLM-driven.

Every one of these is the same pattern: an entity receives natural language, an LLM interprets it, and an action follows. The LLM call is the bottleneck — expensive, slow, and redundant when the system has seen the same intent before. IntentNormaliser already solves this for text resolution. What's missing is wiring it into the agent execution model so that agents can resolve known intents mechanically and only fall back to the LLM for genuinely novel input.

## 2. Core Model — Agent Reflex

An agent reflex is mechanical substitution for the agent's LLM reasoning step. The agent's full pipeline runs unchanged — governance, routing, execution, everything. The only thing that changes is: where the agent would call the LLM to interpret text, IntentNormaliser answers mechanically instead. The result is equivalent — as if the LLM had answered. The agent then proceeds as normal.

```
Text arrives
  │
  ▼
Agent pipeline (unchanged)
  │
  ├─ IntentNormaliser resolves mechanically?
  │    ├─ Yes (AUTO_EXECUTE confidence) → agent proceeds with resolved intent
  │    ├─ Maybe (CONFIRM confidence)    → agent asks for confirmation, then proceeds
  │    └─ No (ESCALATE / Unresolved)    → LLM reasons as usual
  │
  ▼
Agent executes (MCP call, governance workflow, orchestration — whatever it does)
```

The reflex doesn't bypass the agent pipeline — governance, routing, risk classification, and execution all run unchanged. What it bypasses is the LLM's text-interpretation step within that pipeline. For high-confidence known intents, the agent proceeds with a mechanically resolved intent instead of waiting for the LLM to interpret the text. The agent still reasons about execution (risk classification, parameter validation, tool dispatch) — it just doesn't need the LLM to tell it what was asked.

### 2.1 Why this is novel

The concept of mechanical intent resolution before LLM dispatch is not new — Rasa's NLU pipeline, Google Dialogflow, Amazon Lex, and LangGraph conditional routing all resolve intents mechanically. What is novel here is the **self-improving learning loop**: confirmed LLM resolutions feed back into the mechanical tier via `IntentFeedback.confirm()` and `VariationCorpus`, growing mechanical coverage over time. Combined with the composition promotion pipeline (Phase 3), this creates a system that builds its own action vocabulary upward:

- **Day 1:** Every message goes to the LLM. Cost is high.
- **Week 1:** Confirmed LLM resolutions become mechanical patterns via the learning loop. Common commands resolve without LLM calls.
- **Month 1:** The mechanical tier handles the majority of known commands. LLM is reserved for novel input, complex reasoning, and edge cases.

The cost curve drops over time as the agent's reflexes grow. The user experience is identical — they can't tell whether the LLM or the mechanical tier handled their request.

### 2.2 Boundaries

IntentNormaliser resolves text that fits within its mechanical capability — template patterns, variation corpus, and NLP tiers. If the input is too complex, ambiguous, or novel, it returns `Unresolved` or `OutOfScope` and the agent falls back to the LLM. The confidence bands (AUTO_EXECUTE / CONFIRM / ESCALATE) enforce this boundary. The confidence calibration from Phase 2 (#1079) keeps thresholds honest based on observed precision.

The reflex handles recognition. What the agent does with the recognition — single MCP tool call, governance workflow, complex orchestration — is normal agent execution, not a property of the reflex.

### 2.3 Failure semantics

IntentNormaliser resolves text to intents. It does not execute intents. When the executing agent calls a tool or applies a governance act and that execution fails (API error, insufficient funds, invalid parameters, timeout), the failure is handled by the agent's normal error handling — the same path it would take if the LLM had resolved the intent.

The reflex is not a closed-loop system. It does not retry failed executions, fall back to the LLM on tool failure, or attempt alternative resolutions. If the mechanical resolution was correct (the user DID mean "pay bill") but execution fails (payment API is down), the agent reports the execution failure to the user — exactly as it would for an LLM-resolved intent.

For governance acts (§4), the same principle applies: if the IntentNormaliser correctly identifies a governance act but the governance pipeline fails to apply it, the failure is a governance pipeline concern. The extraction layer's job is complete once it returns the correct `DispatchAdvisory`.

## 3. Unified Speech Act Model

All inter-entity communication follows the same model: one entity talks to another. Whether a human says "check my balance" to their life Avatar, one agent sends a governance directive to another, or a user commits to a task — these are all speech acts between entities. Qhorus already models inter-entity communication as governance acts. IntentNormaliser is the mechanical optimization of detecting these speech acts.

Today, life's Avatar sends messages straight to an LLM, bypassing qhorus governance entirely. This design unifies the model: all inter-entity messages flow through qhorus's speech act detection, with IntentNormaliser providing the mechanical tier.

### 3.1 Qhorus as the speech act framework

Qhorus's governance act detection already analyses every dispatched message:

- `GovernanceActDetector.detect(content, type, sender, channelId)` runs extraction layers
- `GovernanceExtractionLayer` enum: `CORPUS_MATCH` (template patterns), `MCP_STRUCTURED` (explicit declarations), `NLP_AUDIT` (placeholder — behaviour deferred)
- `GovernanceActMatchingService` calls `UnifiedTemplateRegistry.match()` for corpus-based detection
- Results produce `DispatchAdvisory` objects with template evidence keys

IntentNormaliser subsumes the corpus matching layer. `TemplateBackedIntentNormaliser` already wraps `UnifiedTemplateRegistry` and adds: four-state resolution (Resolved / Ambiguous / Unresolved / OutOfScope), confidence bands, and the learning loop. The existing corpus patterns become registered intents in the IntentNormaliser.

### 3.2 Build order

The build chain is clean and unidirectional:

```
platform-api          ← IntentNormaliser SPI, IntentResolution, ConfidenceBand
  │
platform              ← TemplateBackedIntentNormaliser, learning loop
  │
qhorus                ← speech act detection, governance act execution
  │
agency                ← agent framework, composable capabilities
  │
life                  ← household domain, Avatar agent
```

No circular dependencies. IntentNormaliser lives in platform. The speech act model lives in qhorus. Agency and life compose both.

**Dependency analysis:** Qhorus currently depends on `platform-api` (for SPIs) and `template-registry` (for `UnifiedTemplateRegistry` / `InMemoryTemplateRegistry` used by governance corpus matching). The IntentNormaliser SPI (`IntentNormaliser`, `IntentResolution`, `IntentFeedback`) is in `platform-api` — no new compile dependency for qhorus.

At runtime, qhorus needs a resolved `IntentNormaliser` implementation. `TemplateBackedIntentNormaliser` lives in the `intent-normaliser` module, which depends on `template-registry-llm` (via `AdaptiveTemplateRegistry` / `UnifiedTemplateRegistry`). However, qhorus is migrating FROM `InMemoryTemplateRegistry` TO IntentNormaliser-backed resolution (§9.1). The migration replaces qhorus's governance corpus matching dependency — `template-registry-llm` replaces the lighter `template-registry` dependency, but this is the intended direction: the LLM cascade (NLP tokenizers, dense embedders, NLI classifier) is what gives IntentNormaliser its resolution depth.

The `intent-normaliser` module is a runtime dependency added to the application assembly (the harness app that deploys qhorus), not a compile dependency of qhorus itself. Qhorus codes against `IntentNormaliser` from `platform-api`.

## 4. Integration: Qhorus

### 4.1 IntentNormaliser-backed extraction layer

The existing `GovernanceExtractionLayer.NLP_AUDIT` placeholder is the hook point. The integration adds an IntentNormaliser-backed implementation:

```java
// In qhorus runtime — new extraction layer implementation
class IntentNormaliserExtractionLayer implements ExtractionLayerHandler {

    private final IntentNormaliser normaliser;
    private final GovernanceActCatalogue catalogue;

    List<DispatchAdvisory> extract(String content, MessageType type,
                                   String sender, String channelId) {
        // GovernanceActCatalogue already maps MessageType → applicable namespaces.
        // A single message type may map to multiple namespaces (e.g., a CHANNEL_MESSAGE
        // could carry task, review, or escalation acts). The layer tries each.
        List<String> namespaces = catalogue.namespacesFor(type);
        if (namespaces.isEmpty()) return List.of();

        List<DispatchAdvisory> advisories = new ArrayList<>();
        for (String ns : namespaces) {
            IntentResolution resolution = normaliser.resolve(content, ns);
            switch (resolution) {
                case Resolved r -> advisories.addAll(toAdvisory(r, type));
                case Ambiguous a -> advisories.addAll(toAmbiguityAdvisory(a));
                case Unresolved u -> {} // no match in this namespace
                case OutOfScope o -> {} // no match in this namespace
            }
        }
        return advisories;
    }
}
```

`GovernanceActCatalogue` (§10 — unchanged) provides the `MessageType → namespace` mapping. The existing catalogue maps each message type to one or more governance corpus namespaces; the IntentNormaliser layer reuses this mapping directly. No new mapping function is needed.

This layer initially fills the `NLP_AUDIT` slot and runs alongside `CORPUS_MATCH` during the transition period. As governance corpus patterns migrate to registered intents (§9.1), IntentNormaliser subsumes corpus matching entirely — it already wraps `UnifiedTemplateRegistry`, so the existing patterns work through it. The `CORPUS_MATCH` layer is eventually removed.

### 4.2 Governance intent registration

Governance acts become registered intents. The five existing corpus namespaces (task, review, escalation, negotiation, implicit) map to IntentNormaliser namespaces:

| Corpus namespace | Intent namespace | Example intents |
|-----------------|-----------------|-----------------|
| `governance:task` | `governance:task` | `commit-to-deliver`, `request-status`, `assign-task` |
| `governance:review` | `governance:review` | `request-review`, `approve`, `reject` |
| `governance:escalation` | `governance:escalation` | `escalate`, `request-intervention` |
| `governance:negotiation` | `governance:negotiation` | `propose-terms`, `counter-offer`, `accept-terms` |
| `governance:implicit` | `governance:implicit` | `implicit-commitment`, `implicit-delegation` |

Corpus YAML patterns migrate to `VariationCorpus` entries — each pattern becomes a variation for its governance act intent. The existing `GovernanceCorpusBootstrap` evolves to register intents via `IntentRegistry` and variations via `VariationCorpus` instead of loading patterns into `InMemoryTemplateRegistry`.

### 4.3 Mismatch detection

The existing mismatch detection between `CORPUS_MATCH` and `MCP_STRUCTURED` layers extends to include the IntentNormaliser layer. When the IntentNormaliser resolves differently from a structured declaration, the mismatch produces a `governance:mismatch` WARNING advisory — the same pattern that exists today.

### 4.4 Feedback loop

When the LLM handles a message that the IntentNormaliser couldn't resolve, and the governance pipeline confirms the act, the confirmation feeds back via `IntentFeedback.confirm()`. The phrasing becomes a new variation for mechanical matching. Next time the same phrasing arrives, the reflex handles it.

For governance acts confirmed by the qhorus pipeline:
1. `GovernanceActDetector` resolves the act (via LLM fallback or structured declaration)
2. The confirmed act is used to construct an `IntentResolution.Resolved`:
   - The act type name maps to an `AtomicIntent` name via `IntentRegistry.resolve(actTypeName, governanceNamespace)`
   - If the intent is registered (exists in IntentRegistry), a `Resolved` is constructed with the registered `AtomicIntent`, the LLM's confidence as `ConfidenceScore`, and extracted parameters as `extractedFields`
   - If the intent is NOT registered (the LLM identified an act type that has no registered intent), `IntentRegistry.register()` creates it first — an intent can exist in the registry without mechanical phrasings, gaining coverage through the learning loop
3. `IntentFeedback.confirm(resolved, originalText)` registers the phrasing as a variation
4. The variation enters the mechanical tier via `VariationCorpus`

The construction responsibility falls on `GovernanceActDetector` (or a collaborating `GovernanceFeedbackAdapter`): it already knows the act type, namespace, and extracted parameters from the LLM/structured resolution. The adapter constructs the `Resolved` and calls `IntentFeedback.confirm()`.

For life (§5), the same pattern applies: when the LLM resolves a household intent and executes a tool, the tool mapping (§5.2) provides the reverse lookup from MCP tool name → `AtomicIntent`. The agent constructs a `Resolved` from the tool call result and feeds the learning loop.

**Session reporting:** `IntentSessionReporter.reportSession()` is called after the extraction layer completes and all governance acts are confirmed. A "session" in governance context is a single message dispatch that produced one or more confirmed governance acts. The `CompositionMode` is `SEQUENTIAL` if the acts have ordering dependencies (e.g., "approve the review then escalate to the board"), `UNORDERED` otherwise (e.g., "request review and assign task"). The extraction layer determines ordering from message structure.

## 5. Integration: Life

### 5.1 Unifying the Avatar into the speech act model

Life's Avatar currently sends messages directly to an LLM via `LifeCognitiveAgentService → AgentSession`. The unification adds two resolution layers before the LLM:

```
Current:
  User text → LifeAvatarResource → LifeCognitiveAgentService → LLM → MCP tools

Unified:
  User text → LifeAvatarResource → qhorus message dispatch
              │
              ├─ Step 1: GovernanceActDetector (extraction layers)
              │   → IntentNormaliser resolves against governance:* namespaces (§4.1)
              │   → Governance act found? → governance pipeline handles it
              │   → No governance act? → continue to step 2
              │
              ├─ Step 2: Agent resolves against household:* namespaces
              │   → IntentNormaliser resolves against household:finance, :maintenance, :calendar
              │   → Household intent found at AUTO_EXECUTE? → agent dispatches tool
              │   → Household intent found at CONFIRM? → agent asks user to confirm
              │   → No household intent? → continue to step 3
              │
              └─ Step 3: LLM fallback
                  → LLM reasons about the text → MCP tools
                  → Confirmed resolution? Feed back to learning loop (§4.4)
```

Step 1 (governance detection) runs inside `GovernanceActDetector` as part of qhorus's extraction layer pipeline (§4.1). Step 2 (household resolution) is a separate `IntentNormaliser` call made by the agent AFTER governance detection completes — household namespaces are NOT registered in `GovernanceActCatalogue`. The agent iterates its configured household namespaces (matching the pattern in §6.1).

The Avatar agent is still the agent. It still owns its MCP tools, its conversation context, its user relationship. The reflex gives it a mechanical fast-path for known commands.

**Concrete mechanism for mechanical resolution:** After governance detection (step 1), the agent iterates its configured household namespaces and dispatches on the first resolved intent:

```java
for (String ns : agentConfig.intentNamespaces()) { // household:finance, :maintenance, :calendar
    IntentResolution resolution = normaliser.resolve(userText, ns);
    switch (resolution) {
    case Resolved r when r.confidence().band() == AUTO_EXECUTE
                      && classifyRisk(r) != HIGH
                      && hasRequiredParameters(r) -> {
        // Map resolved intent to MCP tool call
        ToolMapping mapping = toolMappings.get(r.intent().name());
        Map<String, String> toolParams = mapping.mapFields(r.extractedFields());
        Object result = mcpToolInvoker.call(mapping.toolName(), toolParams);
        // Inject trace for multi-turn context (§7)
        traceInjector.record(r.intent(), result, session);
    }
    case Resolved r when r.confidence().band() == CONFIRM
                      || (r.confidence().band() == AUTO_EXECUTE && classifyRisk(r) == HIGH) -> {
        // Present resolved intent with extractedFields for user confirmation
        session.sendConfirmation(r);
        // User response is handled on the next turn:
        //   - Affirmative ("yes", "correct") → dispatch tool call as above
        //   - Modification ("yes but change to gas bill") → re-resolve modified text via LLM
        //   - Rejection ("no", "cancel") → discard, no action
        // The confirmation exchange is traced (§7) so the LLM has context if it handles
        // the modification or a subsequent turn.
    }
    default -> {} // Unresolved, OutOfScope in this namespace — try next
    }
}
// No household namespace matched — LLM handles (step 3)
agentSession.send(userText);

private boolean hasRequiredParameters(IntentResolution.Resolved r) {
    Set<String> required = r.intent().parameters();
    return required.isEmpty() || r.extractedFields().keySet().containsAll(required);
}
```

**Parameter completeness invariant:** Tool dispatch requires all mandatory parameters (declared in `AtomicIntent.parameters()`) to be present in `extractedFields`. If a user says "pay bill" without specifying which bill, the template match may still produce a `Resolved` with `AUTO_EXECUTE` confidence but `extractedFields` will be empty. The `hasRequiredParameters()` check catches this — the resolution falls through to the LLM, which can ask "Which bill would you like to pay?" This is a dispatch-side guard, not a normaliser-side concern: `TemplateBackedIntentNormaliser` resolves text to intents regardless of field completeness; the agent validates readiness before executing.

**Confirmation flow:** For CONFIRM-band intents (or high-risk AUTO_EXECUTE intents promoted to CONFIRM by §5.3), the agent presents the resolved intent and its parameters to the user via the session's confirmation mechanism. The user responds in the conversation:
- **Affirmative** — the agent dispatches the tool call using the original `Resolved`
- **Modification** — the modified text goes to the LLM for full reasoning (not re-resolved mechanically, since the modification may change the intent)
- **Rejection** — no action; the agent acknowledges the cancellation

The confirmation exchange is traced (§7) so subsequent turns have context.

`ToolMapping` is a per-namespace registry binding `AtomicIntent` names to MCP tool names and field-to-parameter mappings. The mappings in §5.2 are the registration data, not just examples. `LifeHouseholdIntentBootstrap` registers these mappings at startup alongside the intent registrations.

**ToolMapping is consumer-specific, not a shared SPI.** Each consumer has domain-specific mapping needs: life maps intents to MCP tools with field renaming, governance maps intents to governance act execution workflows, other consumers may have parameter type conversion or default injection. The intent-to-action mapping is inherently domain-specific — `IntentNormaliser` resolves text to intents (domain-agnostic), but what an agent DOES with the intent is domain-specific. Each consumer implements its own mapping as part of its integration code.

### 5.2 Household intent registration

Life registers its domain intents in household namespaces:

| Intent namespace | Example intents | MCP tool mapping |
|-----------------|-----------------|-----------------|
| `household:finance` | `check-balance`, `pay-bill`, `transfer-funds` | `get_balance`, `make_payment`, `create_transfer` |
| `household:maintenance` | `book-plumber`, `schedule-repair`, `check-warranty` | `create_life_task(templateRef=maintenance)` |
| `household:calendar` | `schedule-appointment`, `cancel-appointment` | `create_calendar_event`, `delete_calendar_event` |

Intent `extractedFields` map to MCP tool parameters:
- "pay the electricity bill" → intent: `pay-bill`, extractedFields: `{billType: "electricity"}` → tool: `make_payment(billType="electricity")`
- "book a plumber for Tuesday" → intent: `book-plumber`, extractedFields: `{day: "Tuesday"}` → tool: `create_life_task(templateRef="maintenance", deadline="Tuesday")`

### 5.2.1 Session reporting from life

Life calls `IntentSessionReporter.reportSession()` after a conversation turn that resolves to multiple intents — either mechanically (multiple reflex resolutions in one turn) or through LLM resolution followed by feedback construction. A "session" in life context is a single user message that produces multiple resolved intents (e.g., "check my balance and book a plumber for Tuesday" → two resolved intents).

Single-intent turns are not reported — `IntentSessionReporter` silently ignores sessions with fewer than 2 steps (Phase 3 spec §5.1). The `CompositionMode` is `SEQUENTIAL` if the intents have dependency ordering (output of one feeds input of another), `UNORDERED` for independent intents.

### 5.3 Risk classification

Life's existing `LifeActionRiskClassifier` maps `HouseholdActionType` to risk levels. The reflex integrates via an adapter: `AtomicIntent.name()` maps to `HouseholdActionType` through the same ToolMapping registry that maps intents to MCP tools (§5.1). The `classifyRisk()` helper in the §5.1 dispatch code performs this lookup — `LifeActionRiskClassifier` itself is unchanged. `ConfidenceBand` and risk classification compose:

| ConfidenceBand | Risk level | Action |
|---------------|------------|--------|
| AUTO_EXECUTE | Low | Execute directly |
| AUTO_EXECUTE | High | Promote to CONFIRM regardless of confidence |
| CONFIRM | Any | Present to user for confirmation |
| ESCALATE | Any | Full LLM reasoning |

High-risk actions (e.g., large payments) require confirmation even at AUTO_EXECUTE confidence. The risk classifier overrides the confidence band upward, never downward.

**Per-namespace threshold calibration:** `TemplateBackedIntentNormaliser` currently uses static thresholds (0.95 / 0.80) set at CDI construction time. The `CalibrationStore` SPI exists and records per-namespace outcomes, but the wiring from `CalibrationStore.current(namespace)` → `TemplateBackedIntentNormaliser` threshold parameters is not yet implemented. This is a prerequisite for cross-repo integration: governance namespaces should use conservative thresholds (higher auto threshold), while simple household lookups can be more lenient. The wiring is tracked as platform#1108 — `TemplateBackedIntentNormaliser` should consume `CalibrationStore` to derive per-resolution thresholds from `CalibrationState`.

## 6. Integration: Agency

### 6.1 Framework-level capability

Agency provides IntentNormaliser as a composable capability in the agent framework. Since agency is downstream of qhorus, the speech act model is available to all agency-based applications. The integration touches three levels:

**CDI availability:** `IntentNormaliser` is injectable via CDI (already `@ApplicationScoped` from platform's `intent-normaliser` module). No agency code change needed — handlers and executors can inject it directly.

**Namespace binding configuration:** Agent configurations declare which namespaces this agent resolves against. This is a new configuration property on agent definitions:

```yaml
agent:
  name: household-avatar
  intent-namespaces:
    - household:finance
    - household:maintenance
    - household:calendar
```

The namespace list determines which IntentNormaliser namespaces the agent tries on incoming text. Without namespace bindings, the agent does not attempt reflex resolution (pure LLM mode — backward compatible).

**TurnExecutor integration point:** `SpeechSession → TurnExecutor` is the speech pipeline's execution entry point. The integration adds an optional reflex resolution step at the start of `TurnExecutor.execute()`:

```java
// In TurnExecutor — reflex resolution before LLM prompt assembly
if (!agentConfig.intentNamespaces().isEmpty()) {
    for (String ns : agentConfig.intentNamespaces()) {
        IntentResolution resolution = normaliser.resolve(userText, ns);
        if (resolution instanceof Resolved r
                && r.confidence().band() == AUTO_EXECUTE) {
            return executeReflex(r, session); // agent executes with resolved intent
        }
    }
}
// No reflex match — proceed to LLM prompt assembly as normal
return executeLlm(userText, session);
```

Agency doesn't prescribe HOW applications use reflex results — it provides the namespace binding and the TurnExecutor hook. Life's composition (§5) overrides this with richer logic (risk classification, trace injection). Simpler agents use the default TurnExecutor path.

### 6.2 DecisionScope interaction

Agency's `DecisionScope` (STIMULUS_DRIVEN / TASK_ADAPTATION / FULL_AUTONOMY) is orthogonal to `ConfidenceBand`. DecisionScope constrains what the agent is *allowed* to do. ConfidenceBand determines how *confident* the system is about what the user *asked*. Both gates must pass:

| ConfidenceBand | DecisionScope | Result |
|---------------|--------------|--------|
| AUTO_EXECUTE | FULL_AUTONOMY | Execute directly |
| AUTO_EXECUTE | STIMULUS_DRIVEN | Intent is clear but agent can only signal — escalate to supervisor |
| CONFIRM | TASK_ADAPTATION | Present intent to user, execute within task scope if confirmed |
| ESCALATE | Any | Full LLM reasoning regardless of scope |

**Implementation:** The evaluation happens in `TurnExecutor` (§6.1) where both values are available. `DecisionScope` is resolved from the agent's configuration (`agentConfig.decisionScope()`). `ConfidenceBand` is a property of the `IntentResolution.Resolved` returned by IntentNormaliser. The TurnExecutor composes them:

```java
if (resolution instanceof Resolved r) {
    ConfidenceBand band = r.confidence().band();
    DecisionScope scope = agentConfig.decisionScope();

    if (band == ESCALATE) return executeLlm(userText, session);
    if (band == AUTO_EXECUTE && scope == FULL_AUTONOMY) return executeReflex(r, session);
    if (band == AUTO_EXECUTE && scope == STIMULUS_DRIVEN) return escalateToSupervisor(r, session);
    if (band == CONFIRM) return requestConfirmation(r, session);
}
```

"Escalate to supervisor" in STIMULUS_DRIVEN means the agent sends the resolved intent as a structured signal to its supervising agent (via the existing agency supervision channel). The supervisor agent — which has broader `DecisionScope` — decides whether to proceed.

## 7. Context Awareness — Trace Injection

When a reflex handles a request mechanically, the LLM loses context about what happened. If a user says "check my balance" and then "transfer half of that," the LLM needs to know the first exchange occurred.

Trace injection is a runtime configuration, not a design-time decision:

- **Session-level default:** Conversational sessions (Avatar) default to traces on. Automated pipelines default to traces off.
- **Per-request override:** Individual requests can override the session default.

A trace is a compact record injected into conversation history: `[reflex: check-balance → {balance: 4230}]`. This costs prompt tokens on subsequent turns but zero generation tokens — far cheaper than a full LLM roundtrip.

**Trace lifecycle:**

1. **Capture:** When the reflex resolves and the agent executes a tool, the agent captures the tool response. The response is summarised to a compact key-value representation — not the full JSON, but the salient output fields (e.g., `{balance: 4230}` from a detailed balance response).
2. **Storage:** Traces are stored in the agent's per-session conversation history — the same data structure that holds user messages and LLM responses. Each trace is a synthetic assistant-role message in the conversation. Session lifecycle is owned by the agent framework (`AgentSession` / `SpeechSession`), not by IntentNormaliser.
3. **Consumption:** On the next LLM turn (when the reflex doesn't handle the input), the conversation history — including traces — is provided to the LLM as context. The LLM sees what happened during reflex-handled turns and can reference those results.
4. **Bounding:** Traces are bounded by the session's conversation window. Standard conversation history management (sliding window, summarisation) applies to traces the same way it applies to LLM-generated messages.

Without the future `ReflexChatModel` (§8), trace injection is the agent's responsibility — the agent code that branches on `IntentResolution` (§5.1) also handles trace recording.

## 8. ChatModel Integration (Future)

A `ReflexChatModel` wrapping the real ChatModel is the natural implementation for making reflexes transparent. It intercepts user text, tries IntentNormaliser, and for resolved intents synthesises the tool-call response without hitting the LLM API. The agent doesn't know and doesn't need to know.

This is architecturally clean — the ChatModel layer IS where the LLM call happens, so mechanical substitution at this layer is a direct replacement. However, the implementation requires careful handling of:

- Tool schema discovery (the ChatModel needs to know available tools to synthesise valid tool-call responses)
- Multi-turn context (conversation history must include reflex-handled turns per §7)
- Error handling (what happens when the mechanical execution fails — retry via LLM?)

This is noted as future work. The reflex capability is valuable without the ChatModel wrapper — agents can call IntentNormaliser directly and branch on the result.

## 9. Migration Path

### 9.1 Qhorus migration

Qhorus governance corpus matching migrates from `InMemoryTemplateRegistry` to IntentNormaliser in three stages:

1. **Additive:** IntentNormaliser extraction layer runs alongside existing `CORPUS_MATCH`. Both produce advisories. Mismatch detection compares results. Metrics track agreement rate.
2. **Shadow:** IntentNormaliser is primary. `CORPUS_MATCH` runs in shadow mode — results logged but not used for dispatch. Success criteria for Stage 2 → Stage 3 transition:
   - **Agreement rate:** IntentNormaliser and CORPUS_MATCH agree on ≥95% of governance act detections over a rolling 7-day window
   - **Precision:** IntentNormaliser false positive rate ≤ CORPUS_MATCH false positive rate (measured by mismatch advisory rate against MCP_STRUCTURED declarations)
   - **Coverage:** IntentNormaliser resolves ≥ the number of governance acts that CORPUS_MATCH detects (no regression in detection count)
   - **Latency:** IntentNormaliser p99 resolution latency ≤ 2× CORPUS_MATCH p99 (the LLM cascade tiers add latency but must remain bounded)
   - Metrics are emitted via platform observability (Micrometer counters/timers) and evaluated over the full 7-day window before removal proceeds
3. **Removal:** `CORPUS_MATCH` extraction layer removed. `GovernanceCorpusBootstrap` replaced by intent registration. `InMemoryTemplateRegistry` instance no longer produced for governance.

### 9.2 Life migration

Life's Avatar adopts the unified model in two stages:

1. **Bridge:** Avatar messages are dispatched through qhorus governance act detection after LLM processing. The reflex doesn't execute — it observes and feeds the learning loop. Metrics track what the reflex would have handled mechanically. Success criteria for bridge → active transition:
   - **Coverage:** The mechanical tier identifies ≥30% of household intents that the LLM ultimately handles over a rolling 7-day window (the learning loop needs time to build coverage — unlike governance corpus migration where patterns already exist, life starts from zero mechanical coverage)
   - **Precision:** Of the intents the reflex would have resolved at AUTO_EXECUTE confidence, ≥95% match what the LLM actually resolved (measuring agreement between reflex and LLM on the same input)
   - **Parameter completeness:** Of the reflex resolutions that would reach tool dispatch, ≥90% have all required parameters populated (§5.1 parameter completeness invariant)
   - Metrics are emitted via platform observability (Micrometer counters/timers) and evaluated over the full 7-day window before activation proceeds
2. **Active:** Reflex executes for AUTO_EXECUTE confidence. LLM fallback for everything else. Learning loop grows coverage.

### 9.3 Agency adoption

Agency makes IntentNormaliser available as a framework capability. No migration needed — agency doesn't have an existing pattern to replace. Applications opt in when they register domain intents.

## 10. What stays where it is

| Code | Why it stays |
|------|-------------|
| `GovernanceActMatchingService` | Evolves to use IntentNormaliser instead of raw TemplateRegistry — same service, different resolution engine |
| `GovernanceActDetector` | Unchanged — still runs extraction layers, still produces advisories |
| `GovernanceActCatalogue` | Unchanged — still maps message types to applicable namespaces |
| `LifeActionRiskClassifier` | Unchanged — still classifies risk; now composes with ConfidenceBand |
| `LifeCognitiveAgentService` | Evolves to route through qhorus governance act detection before LLM |
| Agency `ChannelAgentDispatcher` | Unchanged — handlers can opt into reflex resolution independently |
| Agency `RoutingStrategy<T>` | Unchanged — routing is about which agent, not what the text means |

## 11. Not in scope

- **ChatModel wrapper implementation** — noted in §8 as future work
- **Specific MCP tool schema for life household intents** — defined during life integration implementation
- **Composition promotion for governance acts** — Phase 3 composition promotion already handles this generically; governance acts that recur as compounds will be promoted automatically
- **Template-registry keyword filter replacement** — the epic (#1052) Phase 4 includes "Wire into template-registry (replace keyword pre-filter, expand AdaptiveTemplateRegistry)". This is about improving template-registry's internal pipeline with IntentNormaliser — a separate concern from wiring IntentNormaliser into consumer repos. Deferred to platform#TBD.
- **Retirement of duplicated implementations** — the epic Phase 4 includes "Retire duplicated implementations identified in Phase 0". The Phase 0 audit identified fragments across platform, neocortex, agency, and life. Retirement requires per-fragment migration plans. Deferred to platform#TBD.
- **Intent namespace scoping model** — intents are namespace-scoped, not tenant-scoped, per the existing IntentNormaliser and VariationCorpus design. `IntentNormaliser.resolve(text, namespace)` has no tenancyId parameter. `IntentRegistry`, `VariationCorpus`, and `IntentFeedback` are all namespace-scoped. The Phase 3 composition promotion pipeline isolates tenant-scoped observation (candidate scoring) from namespace-global registration targets (§7 of the composition spec: "The registration targets are namespace-global, not tenant-scoped — by design"). This is correct for governance intents — governance acts are platform concepts shared across all tenants.

## 12. Implementation Issues

| # | Title | Scale | Complexity | Repo |
|---|-------|-------|------------|------|
| qhorus#564 | IntentNormaliser extraction layer in qhorus | M | Med | qhorus |
| qhorus#565 | Migrate governance corpus patterns to IntentNormaliser intents | S | Med | qhorus |
| qhorus#566 | Governance feedback loop — confirmed acts feed IntentFeedback | S | Med | qhorus |
| qhorus#567 | Governance session reporting — IntentSessionReporter from qhorus | S | Med | qhorus |
| life#157 | Unify life Avatar dispatch through qhorus governance | M | High | life |
| life#158 | Register household intents and MCP tool mappings | M | Med | life |
| life#159 | Life session reporting — IntentSessionReporter from life | S | Low | life |
| agency#610 | Agency IntentNormaliser capability — namespace bindings and TurnExecutor hook | S | Med | agency |
| platform#1109 | Trace injection configuration for reflex context awareness | S | Med | platform |
| platform#1108 | Wire CalibrationStore into TemplateBackedIntentNormaliser for per-namespace thresholds | S | Med | platform |
| TBD | Template-registry keyword filter replacement (Phase 4 epic item — deferred) | M | High | platform |
| TBD | Retire duplicated NLP implementations (Phase 4 epic item — deferred) | M | Med | cross-repo |

**Dependencies:**

- platform#1093 (registerPromotedTemplate on AdaptiveTemplateRegistry) is OPEN and blocks promoted compound intents from being matchable via `IntentNormaliser.resolve()` after restart. This does not block Phase 4 integration — consumers can wire IntentNormaliser and build mechanical coverage through the learning loop. Promoted compound governance acts won't survive restarts until #1093 lands.
- CalibrationStore wiring should land before governance integration goes to shadow mode (§9.1 Stage 2) — without calibrated thresholds, the shadow metrics may not reflect production-quality threshold choices.

Dependency order: qhorus extraction layer → {governance corpus migration, governance feedback loop, governance session reporting} → life unification → {household intent registration, life session reporting}. Agency wiring is independent. Trace injection is independent. CalibrationStore wiring is independent.

## References

- D1–D5 in `wksp/specs/issue-1087-design-cross-repo-integration/decisions.md`
- Phase 1–2 design: `platform/docs/specs/issue-1052-normalisation-engine/2026-12-08-intent-normaliser-design.md`
- Phase 3 design: `platform/docs/specs/issue-1052-normalisation-engine/2026-12-09-composition-promotion-design.md`
- `IntentNormaliser` SPI (platform-api `io.casehub.platform.api.nlp`)
- `TemplateBackedIntentNormaliser` (platform `intent-normaliser` module)
- `GovernanceActDetector`, `GovernanceActMatchingService`, `GovernanceExtractionLayer` (qhorus runtime)
- `GovernanceCorpusBootstrap`, `GovernanceCorpusRegistryProducer` (qhorus runtime)
- `LifeAvatarResource`, `LifeCognitiveAgentService`, `LifeActionRiskClassifier` (life app)
- `ChannelAgentDispatcher`, `RoutingStrategy`, `DecisionScope` (agency-core)
- platform#1052 epic — vision and phase structure
