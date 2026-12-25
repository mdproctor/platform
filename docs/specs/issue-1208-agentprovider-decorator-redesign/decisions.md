## D1: ChatModel decorator chain pattern

**Choice:** Manual ChatModel wrapping (Approach A)
**Alternatives:**
- CDI @Decorator on ChatInvoker interface — adds abstraction layer, requires consumer re-migration across 11 repos, fragile on third-party interface extension
**Rationale:** The manual wrapping pattern is already established and working (TimeoutChatModel → ObservingChatModel → RoutingChatModel). Extending it requires zero new abstractions, no re-migration of consumers, and each decorator is a clean, independently testable ChatModel implementation. The composition point (RouterBeans / ChatModelRouterManualConfig) is explicit and auditable.
**Trade-offs:** Ordering is implicit in wiring code rather than declarative via CDI @Priority. Adding a new decorator requires editing RouterBeans. This is acceptable because the chain composition is already manual for Timeout/Observing/Routing.
**Sources:** RouterBeans.java:68-78, GatedAgentProviderWrapper.java, InputGuardrailDecorator.java, OutputGuardrailDecorator.java, ReflexAgentProvider.java
**Exploration:** quick
**Status:** captured

## D2: Guardrail SPI stays platform-native

**Choice:** Guardrail SPIs use platform-defined types, not LangChain4j types
**Alternatives:**
- Accept ChatRequest/ChatResponse in guardrail SPIs — simpler decorators but leaks LangChain4j into agent-api (which must remain zero-dependency on frameworks)
- Dual SPIs (old + new) — doubles interface surface for no benefit
**Rationale:** agent-api has a zero-dependency constraint. Guardrail SPIs belong in agent-api. ChatModel decorators adapt between ChatRequest and platform types internally.
**Trade-offs:** Slight adapter code in each decorator.
**Sources:** InputGuardrail.java, OutputGuardrail.java, platform CLAUDE.md zero-dependency constraints
**Exploration:** quick
**Status:** captured

## D3: Guardrail SPI parameter type

**Choice:** New `GuardrailContext` record — `record GuardrailContext(String systemPrompt, String userPrompt, String model, ResponseFormat responseFormat)`
**Alternatives:**
- Raw strings — simplest but loses extensibility; adding a field later changes the SPI signature
- Keep AgentSessionConfig — avoids changing guardrail implementations but retains a type that conceptually belongs to the deleted AgentProvider interface
**Rationale:** Purpose-built record for what guardrails actually need. Minimal surface. ChatModel decorators build GuardrailContext from ChatRequest internally. The record lives in agent-api (zero-dependency) alongside the guardrail SPIs.
**Trade-offs:** Existing guardrail implementations (MaxTokenInputGuardrail, JsonSchemaOutputGuardrail) need a minor signature change.
**Depends on:** D2 (platform-native SPIs)
**Sources:** InputGuardrail.java, OutputGuardrail.java, MaxTokenInputGuardrail.java, JsonSchemaOutputGuardrail.java
**Exploration:** quick
**Status:** captured
