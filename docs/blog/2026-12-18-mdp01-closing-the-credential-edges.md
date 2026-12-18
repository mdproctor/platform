---
layout: post
title: "Closing the Credential Edges"
date: 2026-12-18
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [credentials, multi-credential, agent-config, authn]
---

# Closing the Credential Edges

Yesterday we landed multi-credential support — the core change that widens `StaticCredentialStore` from one credential per user per provider to many, each with a name. The store, the resolver, the entity model — all done. But a system that can store named credentials and can't use them from an agent config is half-finished.

Four follow-on issues, all small, all aimed at the same thing: making the name discriminator useful end-to-end.

## Wiring the name into manifests

The agent config manifest is where an agent declares which providers it needs. Until now, `ProviderDeclaration` had `vendor`, `credential` (a ref to an env var or file), and `host`. No way to say "use my 'work' OpenAI key instead of the default."

We added `credentialName` as an optional field — `credential-name` in YAML, alongside the existing `credential` field. These are different concerns: `credential` says *where the API key lives* (env var, file, vault). `credentialName` says *which of your stored credentials to use at runtime*. When present, the resolution endpoint calls the name-qualified `AgentCredentialResolver.resolve` overload. When absent, the default credential is used. The distinction matters because a user might have a "work" key and a "personal" key for the same provider, and their agent config should be able to pick.

## Rotate and revoke by name

The existing `rotate` and `revoke` methods on `StaticCredentialStore` operate on the default credential. With multiple credentials per provider, you need to rotate or revoke a specific one without touching the others.

`rotateByName` scopes the grace-period cycle to a single named credential. If the rotated credential was the default, the new one inherits that status. Other credentials for the same provider are untouched. `revokeByName` does the same scoping for revocation — and if the revoked credential was the default, it promotes the oldest remaining active credential. The pattern mirrors `deleteByName` from the core change.

Both JPA and Spring JPA implementations follow the same logic. The NoOp stubs got overrides too — they need to compile, and a NoOp `rotateByName` that throws `UnsupportedOperationException` is worse than one that returns a placeholder record.

## The purge audit

Credential retention purge runs on a schedule — revoked credentials older than a year get deleted, grace-period credentials past their expiry get cleaned up. The question was whether the purge queries would accidentally delete active credentials when multiple exist for the same provider.

The answer: they're fine. Both `CredentialRetentionPurge` (Quarkus) and `CredentialRetentionScheduler` (Spring) operate on entity-level state — `status` and `updatedAt`/`expiresAt`. Each credential is its own entity with its own lifecycle. No provider-level aggregation, no "find the credential for this provider" logic. We added explicit multi-credential test cases to both — storing two active credentials and one revoked, running the purge, confirming only the revoked one disappears.

## Cleaning up the ambiguity

One piece of dead code from before the multi-credential change: `StaticCredentialRepository.findByActorIdAndProviderAndTenancyIdAndStatus` returned an `Optional` — which, with multiple credentials per provider, would return an arbitrary match. The explicit `...AndIsDefault` variant replaced it everywhere during the core change. Zero callers remained. We removed it.

Small thing, but the kind of thing that bites someone six months from now when they grep for a find method and pick the wrong one.
