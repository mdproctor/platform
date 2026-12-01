---
layout: post
title: "Rules in Plain English: Building an Adaptive NLP Layer That Actually Checks What You Write"
date: 2026-12-01
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [rule-language, nlp, drools, authoring, drl]
series: issue-1015-nl-compositional-layer
---

# Rules in Plain English: Building an Adaptive NLP Layer That Actually Checks What You Write

Business rules written as code are opaque to the people who own the business logic. A compliance officer staring at a DRL file can't verify that "flag transactions over $10,000" actually does what they asked. A claims adjuster can't tell whether the rule for "escalate if the customer has had no payment in 90 days" handles the right edge cases. The usual answer is a template system — fill-in-the-blank forms that constrain the author to a fixed set of patterns. Templates work until they don't. The moment someone needs a pattern the template designer didn't anticipate, they're back to asking a developer.

I wanted something different for CaseHub. A system where domain experts write rules in structured English, the machine verifies them against the data model, and the vocabulary grows as the model evolves. Not templates. Real NLP — tokenisation, shape matching, phrase resolution, type checking, tree normalisation. If the sentence is unambiguous and type-correct, it's accepted. If it's ambiguous or references something that doesn't exist in the model, it's rejected with a diagnostic that tells you why.

## Why This Matters: Real-World Domains

Consider the domains where rule-based decisions drive daily operations:

**Financial services.** Anti-money-laundering rules, credit risk thresholds, transaction monitoring. A compliance team needs to express "flag the customer if they have more than 5 cash deposits over $5,000 in 30 days" and know the system understood it correctly — not "close enough."

**Insurance claims.** Auto-adjudication rules: "approve the claim if the amount is under $500 and the policy is active and the claimant has had no denied claim in 12 months." The business analyst who owns this logic shouldn't need a developer to change "$500" to "$750."

**Healthcare case management.** Clinical pathway rules: "escalate the case if the patient has had no follow-up appointment in 14 days" or "alert if the lab result is outside the normal range and the patient is on a blood thinner."

**Supply chain.** Reorder rules, quality gates, exception handling: "flag the order if the supplier lead time is over 21 days and no alternative supplier has the part in stock."

In every one of these, the person who understands the business logic is not the person who writes code. That gap — between intent and implementation — is where errors live.

## One Structure, Many Variations

The simplest way to see why this isn't a template system is to look at comparisons. One underlying structure — compare a property against a value — produces six natural-language variations:

```
the invoice total is over $10,000
the invoice total is under $1,000
the invoice total is at least $5,000
the invoice total is at most $500
the customer credit score is over 700
the invoice total is between $1,000 and $5,000
```

Each resolves to the same tree type (`Clause.Compare`) with different operators. The checker doesn't match the text against six templates — it matches against a shape pattern with named slots (`${property} is over ${value}`), resolves each slot against the data model, type-checks the result, and normalises the tree so that equivalent forms compare as equal.

The normalisation matters. "Is over 500" and "is at least 501" produce the same tree for whole numbers. "Is more than 30 days ago" and "is over 30 days ago" normalise to the same operator after word-class equivalence. The system doesn't just parse — it understands equivalence.

And the model drives what's accepted. Write `the invoice total is over $10,000` and the checker knows `total` is a money property on `Invoice`, `$10,000` is a currency literal, and the comparison is valid. Write `the invoice name is over $10,000` and it's rejected — `name` is a text property, and text can't be compared with "over." Write `the invoice total is over expensive` and it's rejected — "expensive" isn't a value.

![The NLP pipeline: seven stages from text to typed tree](images/nlp-pipeline.svg)

## Ten Structures, Full Coverage

Comparisons are one structure. The system has ten, each covering a different kind of business rule clause. Here's what they look like in practice, using a billing domain with Customer, Invoice, and Payment entities:

### Comparison — property vs value

The workhorse. Every domain has threshold checks.

```
the invoice total is over $10,000
the customer credit score is under 500
the invoice total is at least $5,000
the invoice total is at most $500
```

In insurance: `the claim amount is over $50,000`. In healthcare: `the patient age is at least 65`. In supply chain: `the order quantity is under 10`.

### Range — inclusive boundaries

```
the invoice total is between $1,000 and $5,000
```

In financial services: `the transaction amount is between $3,000 and $10,000` — the grey zone below the reporting threshold that still warrants review.

### State — enum value checks

```
the invoice is overdue
the invoice is paid
the customer is active
the customer is not active
the invoice is not paid
```

This is the structure that handles status-based logic. Every case management system has status-driven rules: `the case is escalated`, `the claim is denied`, `the order is on hold`. Negation works naturally — `is not paid` checks the inverse without a separate structure.

### Possession — does this entity have a related entity?

```
the customer has an overdue invoice
the customer has no pending invoices
the customer has at least 3 overdue invoices
```

This is where the NLP starts earning its keep. "The customer has an overdue invoice" isn't a simple field check — it's an existential query across a relation. The checker resolves "customer" as the subject, "invoice" as a related type via the `invoices` relation, and "overdue" as a state filter on that related type. The whole thing compiles to an `exists()` pattern in Drools.

In insurance: `the policyholder has a denied claim`. In healthcare: `the patient has an overdue lab result`. In finance: `the account has at least 5 flagged transactions`.

### Windowed possession — existence within a time window

```
the customer has had no payment in 90 days
the customer has had a payment in 30 days
```

This adds temporal context. "Has had no payment in 90 days" is fundamentally different from "has no payment" — it's about recency, not existence. In anti-money-laundering: `the customer has had no transaction in 180 days` (dormant account reactivation). In healthcare: `the patient has had no appointment in 14 days` (follow-up gap).

### Date — against now

```
the invoice due date is more than 30 days ago
the invoice due date is within the last 7 days
the invoice due date is within the next 14 days
```

Three temporal perspectives: past, recent past, and future. In claims: `the claim submission date is more than 90 days ago` (statute of limitations). In case management: `the case created date is within the last 24 hours` (new case triage).

### Date — relative to another date

```
the invoice due date is before the payment date
the invoice due date is after the payment date
the invoice due date is within 7 days of the payment date
```

Cross-property date comparisons. In insurance: `the incident date is before the policy start date` (pre-existing condition). In supply chain: `the ship date is within 3 days of the promised date` (on-time delivery).

### Change detection — threshold crossing

```
the customer credit score drops below 500
the customer credit score rises above 700
```

These don't check current state — they check transitions. In financial services: `the account balance drops below $0` (overdraft). In healthcare: `the patient blood pressure rises above 180` (critical alert). The tree records the direction and threshold; the runtime detects the crossing.

## 24 Clauses, 100% Accepted

We ran all of these through the checker — 24 distinct clauses across the ten structures, every one accepted and type-checked against the billing model:

| Category | Count | All accepted |
|----------|-------|-------------|
| Comparison (5 operators) | 7 | ✓ |
| Range | 1 | ✓ |
| State (with negation) | 5 | ✓ |
| Possession (has/has no/counted) | 3 | ✓ |
| Windowed possession | 2 | ✓ |
| Date against now | 3 | ✓ |
| Date relative | 3 | ✓ |
| Change detection | 2 | ✓ |
| **Total** | **24** | **24/24** |

## Multi-Line Rules: Composing Clauses

Single clauses are the building blocks. The outline parser combines them into multi-line rules with group logic:

```
Rule: escalate large or stale debts
When all of the following hold:
- a customer has an overdue invoice
- any of:
  - the invoice total is over $10,000
  - the customer has had no payment in 90 days
then:
- escalate the customer to collections
```

The rule reads like English. No boolean operators, no parentheses, no code. The group keywords (`all of`, `any of`, `none of`, `exactly one of`, `at least N of`) handle every logical combination. Nesting is by indentation.

The parser checks each condition line against the clause checker, tracks which entities have been introduced (the customer, the invoice), and builds a fully typed `RuleTree`. The tree feeds into a firing analysis that determines for-each vs existential bindings, then a DRL generator compiles the whole thing to Drools rule text that actually runs in a KieBase.

## Adaptive: How the Vocabulary Grows

The vocabulary isn't static. Three mechanisms extend it over time, and this is the key difference from every template system I've seen.

**The model drives the lexicon.** Register a new entity type, property, or enum value in the data model, and the lexicon and clause shapes update automatically. Add a `Priority` enum with values `LOW`, `MEDIUM`, `HIGH` to Invoice, and "the invoice is high priority" starts working. Add a `riskScore` property to Customer, and "the customer risk score is over 80" works. No template to update. No configuration file to edit. The model is the single source of truth.

**Definitions extend the vocabulary with domain concepts.** A definition teaches the system a new adjective:

```
Definition: an invoice is large if all of the following hold:
- the invoice total is over $5,000
```

After this, "a customer has a large invoice" works in rules. The definition is a one-parameter predicate that expands inline. Definitions compose — they can reference other definitions, with cycle detection preventing circular dependencies. In insurance: define "a claim is suspicious if any of: the claim amount is over $50,000, the claimant has had a denied claim in 12 months." Then use "suspicious claim" in rules as naturally as "overdue invoice."

**New structures register new clause shapes.** Each shape is a pattern with named slots that the phrase resolver fills from the data model. Adding a new shape extends what the checker accepts without changing the checker itself. The shape system is a registry, not hard-coded logic. When we need "occurs within N of" for event correlation, or "is trending above" for time series, we register a shape — the pipeline, the type checker, the normaliser all work unchanged.

## The Authoring Loop: LLM Writes, Checker Verifies

The structured English is designed to work with LLM-based authoring. The schema generator produces a description of the data model — entities, properties, enum values, relations, clause forms with examples. An author model reads the schema, writes a rule for a business request, and submits it to the checker.

![The authoring loop: schema + request → author → checker → accept or retry with diagnostics](images/authoring-loop.svg)

If the rule is accepted, it's done — a typed, verified tree ready for compilation. If rejected, the diagnostics guide the next attempt. We ran this loop against 10 natural-language business requests using Claude Sonnet 4.6 on Vertex AI:

| Request | Attempts | Result |
|---------|----------|--------|
| Flag any invoice where the total exceeds $10,000 | 1 | ✓ Accepted |
| Notify when a customer has an overdue invoice | 1 | ✓ Accepted |
| Escalate if the customer credit score drops below 500 | 1 | ✓ Accepted |
| Alert when the invoice due date is more than 30 days ago | 1 | ✓ Accepted |
| Flag customers with no payment in the last 90 days | 1 | ✓ Accepted |
| Notify when an invoice total is between $5,000 and $10,000 | 1 | ✓ Accepted |
| Escalate when the customer has at least 3 overdue invoices | 5 | ✗ Rejected |
| Alert if the customer is suspended | 1 | ✓ Accepted |
| Flag invoices that are not paid | 1 | ✓ Accepted |
| Notify when the customer has no pending invoices | 5 | ✗ Rejected |

**80% first-attempt acceptance.** 8 out of 10 requests produced a valid rule on the first try — no retry needed.

The two failures are instructive. The checker accepts "the customer has at least 3 overdue invoices" and "the customer has no pending invoices" — the existing tests prove it. But the LLM wrote "has at least 3 invoices where the invoice status is overdue" — a verbose paraphrase that doesn't match any registered shape. The diagnostic said `NO_SHAPE_MATCHED` but didn't show the nearest accepted example. With example lines in the diagnostic (#1029), the retry loop should converge to 100%.

The important point: **the checker is the authority**. The LLM proposes, the checker disposes. No hallucinated rules get through. If the checker accepts it, it's type-correct, unambiguous, and compilable. If it doesn't, the author gets a diagnostic, not a silent failure.

## From English to Drools

Accepted rules don't just sit in a tree. The DRL generator compiles them to Drools rule text:

```drl
rule "escalate large or stale debts"
when
    $b0 : Customer()
    exists( Invoice( this memberOf $b0.invoices,
                     status == InvoiceStatus.OVERDUE ) )
then
    channels["actions"].send("escalate-to-collections");
end
```

The generated DRL builds and fires in a real Drools 10.1.0 KieBase. The firing analysis determined that Customer is "for-each" (the rule fires once per customer) and Invoice is "existential" (checked for existence but not iterated). The join uses `this memberOf $b0.invoices` because the data model expresses the relationship as a collection on Customer.

The same NLP front end could target other back ends — MVEL filters for subscription matching (already implemented), SQL where clauses for database queries, or a custom evaluator for in-memory data. The typed tree is the portable intermediate form.

## What This Opens Up

For case management, this changes who can write rules. A compliance officer can write "flag the account if the customer has more than 3 large transactions in 7 days" and the system will check it, compile it, and run it — without a developer in the loop. When the compliance officer changes "$5,000" to "$3,000," they edit the rule directly. When a new regulation requires checking "the transaction country is on the sanctions list," the data model gains a property and the rule works.

For LLM-powered automation, this provides a verification layer. The authoring loop — generate → check → retry with diagnostics — means an AI agent can write rules that are guaranteed to be valid. Not "probably valid." Mathematically verified against the type system, normalised to a canonical form, compilable to executable code.

## What's Next

The checker handles 10 clause structures today. The immediate next step is enriching diagnostics with example lines from the nearest shape match (#1029) — this should push the authoring loop convergence from 80% toward 100%.

After that: run-time statement matching for event-driven rules (#1022), boundary examples for training data (#1023), and temporal sequences with inference (#1024). Each sub-project follows the same pattern — experiments against real data before claiming it works. The measurement is on unseen statements and blind attack sets, judged from the trees, not from how the sentences look.

The underlying principle hasn't changed from when I first designed Drools: rules should be readable by the people who own the business logic. The difference is that "readable" now means "writable" — and the machine verifies every word.
