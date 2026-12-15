<!-- GENERATED FILE — do not edit directly.
     Edit claude-md.yaml in this repo + platform.yaml in parent,
     then run: python3 ../parent/docs/claude-md/generate.py
     Source: docs/claude-md/template.md + platform.yaml + claude-md.yaml -->

# CLAUDE.md

**Name:** casehub-platform

## CaseHub Platform Context

**This repo:** Zero-dependency foundational SPIs, types, and agent infrastructure

**CaseHub** is a 31-repo Quarkus/Java platform for accountable multi-agent AI systems.
Four tiers:
- **Foundation:** platform, ledger, work, qhorus, eidos, neocortex, connectors, worker, ras, desiredstate, iot, pages, mosaic
- **Orchestration:** engine
- **Integration:** agency, claudony, workers, openclaw, ops, chat-app, casehub-langchain4j
- **Applications:** aml, clinical, devtown, life, drafthouse, quarkmind, soc, fsitrading, scaffold

This repo sits in the **foundation** tier.

**Pre-release discipline:**
- Best design is paramount — APIs can change across repos. No backward compatibility constraints.
- Right work in the right repo. Check platform docs first: does this already exist? Is this the right owner?
- Check decisions against the platform for coherence. Don't reinvent what another repo provides.

**Documentation — read via parent, write locally:**

Read all docs — including this repo's — through parent:
- `../parent/docs/INDEX.md` — start here, links to every repo and topic
- `../parent/docs/brief/PLATFORM-BRIEF.md` — full capability catalog
- `../parent/docs/repos/<name>/` — any repo's guides via submodule
- GitHub fallback: `https://raw.githubusercontent.com/casehubio/parent/main/docs/`

Parent aggregates all 31 repos as submodules under `docs/repos/<name>/`.
That includes this repo — don't follow links back into your own repo
through parent; you're already here.

Parent is READ-ONLY. Never commit or write to parent.

Write guide updates to this repo's local copies:
- `docs/guides/consumer-guide.md`
- `docs/guides/contributor-guide.md`

CI syncs local guides into parent's copies automatically.

---

## Project Type

**Type:** java
**Stack:** Java 21 (on Java 26 JVM), Quarkus 3.39.3

---

## Work Tracking

**Issue tracking:** enabled
**Repository:** casehubio/platform

All commits reference an issue — `Refs #N` or `Closes #N`. Before implementation,
check for an active issue. If none, run issue-workflow Phase 1 first.

---

## Documentation Index

| Topic | Document | Section |
|-------|----------|---------|
| Module structure (260+ modules) | `docs/guides/contributor-guide.md` | §Module Structure |
| Three-layer model | `docs/guides/contributor-guide.md` | §The Three-Layer Model |
| @DefaultBean displacement | `docs/guides/contributor-guide.md` | §@DefaultBean Displacement Pattern |
| Alpha network (Rete pattern) | `docs/guides/contributor-guide.md` | §Alpha Network |
| Agent infrastructure | `docs/guides/contributor-guide.md` | §Agent Infrastructure |
| Simulation framework | `docs/guides/contributor-guide.md` | §Simulation Framework |
| Modules to depend on | `docs/guides/consumer-guide.md` | §Modules to Depend On |
| Key abstractions & SPIs | `docs/guides/consumer-guide.md` | §Key Abstractions and SPIs |
| Spring Boot quick start | `docs/guides/consumer-guide.md` | §Spring Boot |
| Configuration reference | `docs/guides/consumer-guide.md` | §Configuration |
| Notification data flow | `docs/guides/contributor-guide.md` | §Notification Data Flow |
| Access control architecture | `docs/guides/contributor-guide.md` | §Access Control Architecture |
| Preference management | `docs/guides/contributor-guide.md` | §Preference Management Architecture |
| Subject view architecture | `docs/guides/contributor-guide.md` | §Subject View Architecture |
| DID resolution | `docs/guides/contributor-guide.md` | §DID Resolution -- Composite Pattern |
| Agent configuration manifest | `docs/guides/contributor-guide.md` | §Agent Configuration Manifest |
| Authentication | `docs/guides/consumer-guide.md` | §Authentication |
| User registration | `docs/guides/consumer-guide.md` | §User Registration |
| Notifications & subscriptions | `docs/guides/consumer-guide.md` | §Notifications and Subscriptions |
| REST APIs | `docs/guides/consumer-guide.md` | §REST APIs |

---

## Build & Test

```bash
mvn --batch-mode install                 # full build
mvn --batch-mode deploy -DskipTests      # CI only
```

**GitHub Packages:** `server-id: github` at `https://maven.pkg.github.com/casehubio/*`

**Use `mvn` not `./mvnw`** — wrapper not configured.

**Versions:** Quarkus `3.39.3`, casehub `0.4-SNAPSHOT`. Bump together across all repos.

---

## Zero-Dependency Constraints

- `platform-api/` must remain zero-dependency — no Quarkus, no JPA, no casehubio imports. Pure Java only.
- `yaml-plugin-api/` must remain zero-dependency and J2CL-safe.
- `yaml-core/` depends only on yaml-plugin-api — remains transitively zero-dep.
- Every SPI in platform-api gets a `@DefaultBean` implementation in platform.


---

## Critical Gotchas

These cause silent failures — read before making changes in the relevant area.

- **`NoOpPreferenceStore` is `@DefaultBean`.** Silently returns empty for all preference reads. Add `casehub-platform-config` or `casehub-platform-persistence-jpa` to get real preference resolution.
- **`NoOpCaseMemoryStore` is `@DefaultBean`.** Silently returns empty for all memory reads. Add a memory backend module to activate.
- **`NoOpServiceConnectionProvider` is `@DefaultBean`.** Returns DISCONNECTED and throws on `getAccessToken()`. Add `casehub-platform-oidc` for real OAuth connections.
- **`NoOpProviderConfigStore` is `@DefaultBean`.** Silently discards all provider credential writes and returns empty for all reads. Config seeding writes to this store — if no real implementation is on the classpath, all discovered OAuth providers will silently have no credentials. Add `casehub-platform-authn-inmem` or `casehub-platform-authn-social-jpa` to get real credential storage.
- **`NoOpMockProviderFactory` is `@DefaultBean`.** Returns `Optional.empty()` for all mock provider creation. Mock OAuth providers defined in provider JSON (with `mock: true`) will be silently skipped. Add `casehub-platform-authn-inmem` to get real mock providers in dev/test.
- **Do NOT combine `-inmem` and `-jpa` modules in the same scope.** Both provide `@Alternative` beans — CDI ambiguity is silent until a specific injection fails.
- **`exec.skip` kills engine codegen.** Use `skipFrontend` instead — checked only by mosaic POM's exec-maven-plugin executions.

---

## IntelliJ MCP Tools

Two servers available: `mcp__intellij__*` and `mcp__intellij-index__*`. Prefer IntelliJ over Bash for all code navigation. Check availability at session start.


---

## Writing Style Guide

Blog and diary entries: load `~/claude-workspace/writing-styles/blog-technical.md` before drafting.
