---
layout: post
title: "Cracking Open the CDI Shell"
date: 2026-12-31
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [architecture, modularity, cdi, extraction]
---

# Cracking Open the CDI Shell

CaseHub has always been a Quarkus-first platform. Every module assumed CDI was in the room — `@ApplicationScoped` on the implementation class, `@Inject` on the constructor, Quarkus on the classpath. That works until someone wants just the PDF renderer in a GitHub Action, or just the signing logic in a serverless function, or just the guardrails around a bare langchain4j call.

The platform-wide audit to enable three consumption patterns — Full CaseHub, framework integration, standalone library — started chipping away at that assumption today. Four modules got the treatment: PDF generation, EU DSS document signing, AI guardrails, and playbook execution.

## The Pattern

The extraction follows a shape already established by `governance-core` and `intent-normaliser-core`: split each module into a `-core` that holds the actual logic (pure Java, no container framework) and a thin CDI wrapper that wires it into Quarkus.

![Core/wrapper split pattern](images/core-wrapper-pattern.svg)

The `-core` module depends only on `platform-api` plus whatever domain libraries the logic actually needs — openhtmltopdf for PDF, EU DSS and BouncyCastle for signing, langchain4j-core and Jackson for guardrails. The wrapper module depends on the `-core` plus `quarkus-arc`, and contains a `Beans` class with `@Produces` methods that construct the core classes using CDI-resolved config.

The result: `new OpenHtmlToPdfGenerator()` works. No container. No classpath scanning. No bean discovery. A 15-line `main()` method can generate a signed PDF.

## What Moved

![Three of the four new core modules and their dependencies](images/core-modules-deps.svg)

**platform-pdf-core** was the simplest — one source file, six font resources, three tests. The only CDI tie was `@ApplicationScoped` on the class itself. Strip the annotation, move the file, done. The CDI wrapper is four lines of `PdfBeans`.

**platform-signing-core** was more involved. Ten source files across three packages: document signing (PAdES, CAdES), certificate lifecycle monitoring, and tenant key resolution. Four of the classes had dual constructors — a `@Inject` constructor taking `DssSigningConfig` (SmallRye `@ConfigMapping`) and a plain-Java constructor taking raw parameters. The extraction kept the plain constructors and dropped the CDI ones. `TrustedListManager` also had a `@PostConstruct` for the initial trusted list load — that became a public `init()` method the caller invokes when ready. `SigningBeans` in the CDI wrapper does what the annotations used to: pulls config values from `DssSigningConfig` and passes them to the plain constructors.

Two things stayed in the CDI module: `DssSigningConfig` itself (SmallRye `@ConfigMapping` is inherently framework-bound) and `CertificateExpiryScheduler` (Quarkus `@Scheduled` for periodic certificate checks).

**guardrail-core** had an interesting conversion. `MaxTokenInputGuardrail` used `@ConfigProperty` for field injection — a package-private `int maxTokens` field that CDI populated. The core version takes `maxTokens` as a constructor parameter. `GuardrailBeans` in the CDI wrapper reads the config property and passes it to the constructor. The other three files — `InputGuardrailChatModel`, `OutputGuardrailChatModel`, `JsonSchemaOutputGuardrail` — were already CDI-free or needed only the `@ApplicationScoped` annotation removed.

**playbook-runner-core** was a different shape. The other three extractions stripped CDI annotations from existing classes and moved them. The playbook runner's core logic — `PlaybookRunnerCore` — was already CDI-free, living in `yaml-step-runtime`. The problem was at the wrapper level: both `PlaybookBeans` (Quarkus) and `PlaybookAutoConfiguration` (Spring) duplicated the same runner-creation logic — resolve the resource root, construct `PlaybookRunnerCore` with the right dependencies, delegate `run()` and `validate()`. The extraction created a new `PlaybookService` class that consolidates that shared logic, and both wrappers now delegate to it. The module depends on `yaml-test-core`, `coordination-core`, and `playbook-compiler` — heavier than the other three, but that reflects the playbook system's deeper dependency graph.

![Playbook runner dual-wrapper consolidation](images/playbook-runner-core-split.svg)

## The Dual-Constructor Trick

The signing module's dual-constructor pattern is worth noting because it's a common intermediate state. Classes like `DssDocumentSigningService` had both:

```java
@Inject
DssDocumentSigningService(SignatureTokenProvider tokenProvider,
                          DssSigningConfig config) {
    this(tokenProvider, config.padesProfile(), config.tsaUrl().orElse(null));
}

DssDocumentSigningService(SignatureTokenProvider tokenProvider,
                          SigningProfile profile, String tsaUrl) {
    // actual field assignment
}
```

The CDI constructor was just a config-unwrapping adapter. The plain constructor did the real work. The extraction keeps only the second one — the CDI wrapper's `@Produces` method now does what the `@Inject` constructor used to.

This isn't always so clean. If a class's CDI constructor does real work beyond config resolution — event registration, lifecycle hooks, service discovery — the split requires more thought. These three modules were straightforward because their CDI involvement was shallow: annotations and config binding, not deep container integration. The playbook runner was a different case entirely — the CDI involvement was shallow too, but the extraction created something new rather than just moving existing code.

## What This Opens Up

The immediate motivation is devtown's Declarative Review Intelligence work, which packages reflex dispatch as a standalone GitHub Action. But the broader value is making CaseHub's document processing and AI safety capabilities available outside the Quarkus container. PDF generation, document signing with eIDAS compliance, input/output guardrails on langchain4j models, playbook execution without a container — these are capabilities that any Java application could use, not just CaseHub deployments.

The platform audit has more modules to go, but the pattern is now well-worn enough that each extraction is mechanical: identify CDI ties, determine what's config-binding vs deep integration, split, wire the `Beans` class, verify tests pass in the core module without a container. The playbook runner showed the pattern adapts to cases where the core logic already exists elsewhere — the extraction creates the missing convenience layer rather than moving code.
