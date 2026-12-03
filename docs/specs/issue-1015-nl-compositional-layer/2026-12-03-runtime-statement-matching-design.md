# Run-time statement matching — design (sub-project 3 of casehubio/platform#1022)

Status: draft 2026-12-03. Decisions D1–D39 are in `research/decisions.md`; decisions D40–D53 (this sub-project) are in the workspace at `wksp/specs/issue-1022-runtime-statement-match/decisions.md`. Experiment write-ups are in `research/`.

## 1. Summary

Run-time statements — conditions, facts, and normative statements exchanged by agents — are matched to typed trees with no model at run time. Matching operates in three strictness tiers (strict, schema, flexible), each additive on the previous. Every accepted reading is independently verified by conservation, construction rules, "no invented things", and consistency checks. Statements that no tier matches follow the miss path: diagnostics, external normalisation, and admission of exact-statement entries for future occurrences.

```
input       the invoice total is over $10,000
tier        strict (canonical match)
tree        Compare(Nav(root, Customer.invoices), GT, Money(10000))
verified    conservation ✓, construction ✓, no-invented-things ✓, consistency ✓
result      Accepted (CONDITION)

input       a customer's overdue invoice total exceeds $5,000
tier        schema (EQ stage rewrites "exceeds" → "is over"; pre-pass normalises possessive)
tree        Compare(Nav(root, Customer.invoices), GT, Money(5000))
verified    all ✓
result      Accepted (CONDITION)

input       the customer has an overdue bill
tier        flexible (assembler: "bill" classified as MODEL alias for Invoice)
tree        Exists(Nav(root, Customer.invoices), filter=State(Invoice.status, overdue))
verified    all ✓ (pending release gate)
result      Accepted (CONDITION) — only if flexible tier is enabled for this namespace

input       remind the borrower about their payment schedule
tier        all tiers fail
diagnostic  strict: no shape matched; schema: "borrower" unknown after all rewrites;
            flexible: "remind" UNKNOWN, "schedule" ambiguous (2 type assignments)
result      Unmatched → miss path → external normalisation → exact-statement entry
```

## 2. Scope

**In**
- `StatementMatcher`: tier orchestrator with `TierConfig` (tier per namespace). Additive tiers: strict ⊂ schema ⊂ flexible (D40).
- Structural pre-pass for schema tier: 7 composable stages as `String → List<String>` transforms, ordered by safety (D41, D47).
- Type-driven assembler for flexible tier: word classification, exhaustive tree enumeration, accept-if-one (D44, D48).
- Independent verification pipeline: conservation (existing, promoted to gate), construction rules (existing, promoted to gate), "no invented things" (new, D49), consistency check (new, D50).
- `ItemChecker`: universal entry point for multi-statement items with names, pronouns, generate-and-test (D43).
- Fact statements and name-typing forms: `FACT` and `NAME_TYPE` shape categories, `StatementKind` marker (D51).
- Admission: `AdmissionStore` SPI in `rule-language-api`, in-memory default in `rule-language`, exact-statement entries with canonical-text keys and value-slot placeholders (D45, D52).
- Miss-path diagnostics: tiered structured rejection reasons (D53).
- Experiment harness: Java JUnit with TSV sentence/attack sets (D46).
- Slot ambiguity enumeration fix in `ClauseChecker` (prerequisite from work notes).

**Out, and where it goes**
- Persistence for `AdmissionStore`: separate module implementing the SPI. Deferred until repetition rates are measured.
- Waiting consumers (whether a consumer may wait for normalisation for the current occurrence): open decision.
- Widening automatic admission (the seven further checks from round 8): not a precondition.
- Rule validation system (range contradictions, tautological conditions, unreachable branches): separate system operating on the same typed trees, not part of NLP matching. D50 notes the integration point.
- Sub-project 4 (#1023): boundary examples and the evaluator.
- Sub-project 5 (#1024): event sequences, backward chaining.

## 3. Architecture

### 3.1 Component diagram

```
                            ┌─────────────────────────────────┐
                            │        StatementMatcher         │
                            │  (tier orchestrator, immutable)  │
                            └────┬────────────┬───────────────┘
                                 │            │
                    ┌────────────┤            ├──────────────┐
                    ▼            ▼            ▼              ▼
             ┌────────────┐ ┌────────┐ ┌──────────┐  ┌────────────┐
             │ Admission  │ │  Item  │ │ Pre-pass │  │ Assembler  │
             │  Lookup    │ │ Checker│ │ Pipeline │  │            │
             └────────────┘ └───┬────┘ └────┬─────┘  └────────────┘
                                │           │
                                ▼           ▼
                          ┌──────────────────────┐
                          │    ClauseChecker      │
                          │  (single-line match)  │
                          └──────────┬────────────┘
                                     │
                                     ▼
                          ┌──────────────────────┐
                          │  Verification Pipeline│
                          │  conservation         │
                          │  construction rules   │
                          │  no invented things   │
                          │  consistency           │
                          └──────────────────────┘
```

### 3.2 Execution flow

```
StatementMatcher.match(text, rootType, namespace):

  1. Admission lookup (O(1))
     ├─ hit → re-verify stored tree against current verification pipeline
     │        ├─ passes → return Accepted(tree, source=ADMITTED)
     │        └─ fails  → invalidate entry, proceed to step 2
     └─ miss → proceed to step 2

  2. Run all configured tiers, collect readings
     strict:   ItemChecker → ClauseChecker on original text
     schema:   ItemChecker → PrePassPipeline → ClauseChecker on each candidate
     flexible: ItemChecker → Assembler on original text (if schema missed)

  3. Deduplicate readings by normalised tree
     ├─ 0 distinct trees → Unmatched(diagnostics from all tiers)
     ├─ 1 distinct tree  → proceed to step 4
     └─ 2+ distinct trees → Ambiguous(readings)

  4. Verify the accepted reading (batch — all verifiers run)
     ├─ all pass → Accepted(tree, source=tier, verifications)
     └─ any fail → Rejected(tree, verification failures)
```

### 3.3 Module placement

| Component | Module | Package |
|---|---|---|
| `StatementMatcher`, `TierConfig`, `MatchResult` | `rule-language` | `io.casehub.rule.language.matching` |
| `ItemChecker` | `rule-language` | `io.casehub.rule.language.matching` |
| `PrePassPipeline`, stages | `rule-language` | `io.casehub.rule.language.prepass` |
| `Assembler`, `WordClassifier` | `rule-language` | `io.casehub.rule.language.assembler` |
| `VerificationPipeline`, verifiers | `rule-language` | `io.casehub.rule.language.verification` |
| `AdmissionStore` SPI | `rule-language-api` | `io.casehub.rule.language.api` |
| `InMemoryAdmissionStore` | `rule-language` | `io.casehub.rule.language.admission` |
| `ExactStatementEntry` | `rule-language-api` | `io.casehub.rule.language.api` |
| `StatementKind`, `MatchDiagnostic` | `rule-language-api` | `io.casehub.rule.language.api` |
| `ConsistencyCheck`, `ConsistencyViolation` | `rule-language` | `io.casehub.rule.language.verification` |
| `NoInventedThingsCheck` | `rule-language` | `io.casehub.rule.language.verification` |

### 3.4 Thread safety

`StatementMatcher`, `ItemChecker`, `PrePassPipeline`, `Assembler`, and `VerificationPipeline` are immutable after construction and safe for concurrent use from virtual threads. No mutable state, no `synchronized` blocks.

`InMemoryAdmissionStore` uses `ConcurrentHashMap` for thread-safe access.

Note: the existing `ClauseChecker.generatingExamples` boolean is a re-entrancy guard that is not thread-safe under concurrent calls. This is a pre-existing defect outside this sub-project's scope.

## 4. Tier definitions

### 4.1 Strict tier

The canonical checker: ClauseChecker on the original text with no rewrites. Accepts only exact matches against registered clause shapes with word-class normalisation (D20 equivalences, contractions, ignorable words).

This is the only tier established as fit where a wrong reading has consequences (research report §8, §11).

### 4.2 Schema tier

Strict plus the structural pre-pass. The pre-pass generates candidate texts from the original; each candidate is checked by ClauseChecker. Accept only if exactly one candidate produces exactly one tree.

Coverage: 83–92% of unseen conditions from writers given the schema (round 9 held-out). Not yet established as fit for consequential use — construction rules need re-attack on a new blind set.

### 4.3 Flexible tier

Schema plus the type-driven assembler. The assembler runs on text that the schema tier failed to match. It classifies every word, rejects unknowns, generates every well-typed tree, and accepts if exactly one remains.

Coverage for writers without the schema: 40–60% first-choice phrasing. Wrong-accept rate under attack: ~24%. **Not enabled for any use where a wrong reading has consequences** until "no invented things" and the consistency check are built, the conservation word list and tree reading are complete, and a new unseen set and blind attack set have been run (D25, D26).

### 4.4 Namespace configuration

```java
public record TierConfig(Map<String, Tier> namespaceTiers) {
    public enum Tier { STRICT, SCHEMA, FLEXIBLE }
    public Tier tierFor(String namespace) {
        return namespaceTiers.getOrDefault(namespace, Tier.STRICT);
    }
}
```

Default: STRICT for all namespaces. Rule namespaces always use STRICT (rules are authored, not matched at run time).

## 5. Pre-pass pipeline

### 5.1 Stage interface

```java
@FunctionalInterface
public interface PrePassStage {
    List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model);
}
```

Each stage returns a list of candidate texts. Most stages return either `List.of(rewritten)` (one candidate) or `List.of()` (no rewrite applicable — original passes through).

### 5.2 Pipeline orchestration

```java
public class PrePassPipeline {
    private static final int MAX_CANDIDATES = 64;
    private final List<PrePassStage> stages;

    public List<String> run(String input, Lexicon lexicon, ModelDescriptor model) {
        List<String> candidates = List.of(input);
        for (PrePassStage stage : stages) {
            List<String> next = new ArrayList<>();
            for (String candidate : candidates) {
                List<String> rewrites = stage.rewrite(candidate, lexicon, model);
                if (rewrites.isEmpty()) {
                    next.add(candidate);
                } else {
                    next.addAll(rewrites);
                }
                if (next.size() > MAX_CANDIDATES) {
                    return candidates; // cap exceeded — return pre-stage candidates
                }
            }
            candidates = next;
        }
        return candidates;
    }
}
```

### 5.3 Stages (ordered by increasing aggressiveness)

| Order | Stage | What it does | Typical branching |
|---|---|---|---|
| 1 | SPLIT | Detects sentence boundaries and `;` separators. Splits multi-statement text into individual lines. | 1 → N (N = sentence count) |
| 2 | EQ | Closed equivalent wordings: maps alternative phrasings to canonical form. E.g., "exceeds" → "is over", "fewer than" → "less than". The equivalence set is closed — only listed pairs. | 1 → 1 |
| 3 | REF | Reference rewrites from the model: resolves possessive and prepositional references. E.g., "the customer's invoice" → "the invoice of the customer" when the model has a `Customer → invoices` relation. Deterministic from model relations. | 1 → 1 |
| 4 | CTX | Back-reference binding: resolves `the <type>` references to things introduced earlier in the item (by `a`/`an`). Same-line back-reference within a single clause. | 1 → 1 |
| 5 | CLAUSE | Coordination and relative clause splitting: "the customer who has an overdue invoice and a low credit score" → two clauses. `with` phrases split. Relative clauses detached. This is the most aggressive stage — round 9 attack wrong accepts came from here, caught by verification. | 1 → 1–3 |
| 6 | FP | Formal phrase normalisation: standardises number formats (e.g., "1,000" → "1000"), date formats, and whitespace normalisation. Ensures literals match the pre-tokeniser's expected formats. | 1 → 1 |
| 7 | L1FIX | Name-after-comparator fix: handles cases like "the amount is over Mark's limit" where a capitalised name appears after a comparator. Prevents the name from being consumed as part of the value. | 1 → 1 |

Invariant: every rewrite produced by EQ on text that already matches strict produces the same normalised tree as the strict match. If this invariant is violated for an equivalence pair, the pair is invalid and must be removed.

## 6. Type-driven assembler

### 6.1 Mechanism

```
Input:  "the customer has an overdue bill"

Step 1 — Classify every word:
  the:GLUE  customer:MODEL(Customer)  has:GLUE  an:GLUE
  overdue:MODEL(Invoice.status.overdue)  bill:MODEL(Invoice, alias)

Step 2 — Unknown check:
  All words classified → proceed (no UNKNOWN)

Step 3 — Enumerate well-typed trees:
  Candidate 1: Exists(Nav(root, Customer.invoices), filter=State(Invoice.status, overdue))
  ... (type-compatibility pruning eliminates incompatible combinations)

Step 4 — Accept if exactly one:
  1 distinct tree after normalisation → Accepted
```

### 6.2 Word categories

| Category | Description | Examples |
|---|---|---|
| MODEL | Type words, property words, enum values, relation words, registered aliases | customer, invoice, overdue, amount |
| LITERAL | Numbers, money, dates, durations, quoted text | $10,000, 90 days, "Acme" |
| CRITICAL | Negation, comparators, quantifiers — meaning-carrying function words | not, over, under, at least, no |
| GLUE | Articles, prepositions, auxiliaries, conjunctions — structural words | the, a, of, has, is, an |
| UNKNOWN | Not in any category | borrower, remind, schedule |

### 6.3 Hard bound

`MAX_TREES = 1000`. If enumeration exceeds this count, the assembler aborts and reports the clause as unmatched with a diagnostic: "too many candidate readings — clause is too ambiguous for the flexible tier."

### 6.4 Release gate

The flexible tier is not enabled for any namespace where a wrong reading has consequences until:
1. "No invented things" check is built and passes on the existing test corpus
2. Consistency check is built
3. Conservation word list and tree reading are complete (no canonical statement is rejected by conservation)
4. A new unseen set and blind attack set have been run
5. The wrong-accept rate under attack is reported, and the release threshold is decided from it

## 7. Independent verification

### 7.1 Pipeline

All four verifiers run on every accepted reading (batch). All failures are reported. A failing verification rejects the whole statement — it never leaves another reading accepted.

```java
public class VerificationPipeline {
    public VerificationResult verify(Clause tree, String originalText,
                                      Lexicon lexicon, ModelDescriptor model,
                                      List<Clause> itemContext) {
        List<VerificationFailure> failures = new ArrayList<>();
        failures.addAll(conservationCheck.check(tree, originalText, lexicon));
        failures.addAll(constructionRules.check(tree, model));
        failures.addAll(noInventedThings.check(tree, itemContext, model));
        failures.addAll(consistencyCheck.check(itemContext, model));
        return failures.isEmpty()
            ? VerificationResult.passed()
            : VerificationResult.failed(failures);
    }
}
```

### 7.2 Conservation check (existing, promoted to gate)

Every meaning-carrying word in the text must appear in the tree, same count, same polarity. Every name in the text must be a name in the tree. UNKNOWN word → reject. Never adds an accept — only removes wrong ones.

Existing implementation: `ConservationCheck` in `rule-language`. Currently used for diagnostics only. This sub-project promotes it to a verification gate.

### 7.3 Construction rules (existing, promoted to gate)

Relation direction, modifier attachment, kind-word after possessive, no self-comparison, indefinite inside negation, naming forms. Existing implementation in experiments (round 11 FIX). This sub-project ports the experiment code to production and promotes it to a gate.

### 7.4 "No invented things" check (new)

A definite reference (`the customer`) with no prior introduction in the item must resolve through exactly one model relation from an already-bound thing. Zero relations → reject. Two or more → reject (ambiguous).

```java
public class NoInventedThingsCheck {
    public List<VerificationFailure> check(Clause tree,
                                            List<Clause> itemContext,
                                            ModelDescriptor model) {
        // For each Thing.Bound in tree:
        //   if definite (not introduced by a/an in this item):
        //     count model relations from already-bound things that reach this type
        //     0 → failure("definite with no antecedent", thingType)
        //     2+ → failure("ambiguous antecedent", thingType, candidates)
    }
}
```

### 7.5 Consistency check (new)

Detects contradictory single-valued property assertions on the same bound thing within one item.

Single-valuedness: enum properties (a type has one status value at a time) are single-valued by default. A `singleValued` flag on `PropertyDescriptor` makes this explicit. If the flag is absent, enum properties are assumed single-valued; non-enum properties are assumed multi-valued.

```java
public class ConsistencyCheck {
    public static List<ConsistencyViolation> check(List<Clause> trees,
                                                    ModelDescriptor model) {
        // Group State assertions by (boundThing, member)
        // For each group where member is single-valued:
        //   if 2+ different values → violation
    }
}
```

Integration point for future rule validation: the function operates on typed trees from `rule-language-api`. A future rule validation system can call it on condition groups from a `RuleTree`, passing the broader scope it needs (conditions + actions, binding relationships). The rule validator defines its own contract — this function is one of its tools, not an interface it must implement.

## 8. Multi-statement items

### 8.1 ItemChecker

Universal entry point. Single-line items (list of one) delegate to ClauseChecker directly. Multi-line items handle name/pronoun resolution by generate-and-test.

```java
public class ItemChecker {
    public ItemResult check(List<String> lines, TypeId rootType,
                            Lexicon lexicon, ModelDescriptor model) {
        if (lines.size() == 1) {
            return checkSingleLine(lines.get(0), rootType, lexicon, model);
        }
        return checkMultiLine(lines, rootType, lexicon, model);
    }
}
```

### 8.2 Name and pronoun resolution

Within an item, names (`customer A`, `order B`) and pronouns (`the customer`, `the other order`) generate candidate readings. Each reading assigns bindings. All candidates are checked; accepted only if exactly one distinct tree set remains.

Rules (from D22):
- No pronoun reaches outside its item
- No gender/animacy inference
- Different letters always mean different things
- `another` introduces a different thing of the same type
- Something introduced inside `any of:`, `none of:`, `not:` etc. cannot be referred to outside

### 8.3 Combinatorial bound

Mean 4.1 readings per item (max 44 observed in experiments). No hard cap beyond the per-tier caps (pre-pass: 64 candidates, assembler: 1000 trees).

## 9. Fact statements and name typing

### 9.1 New shape categories

| Category | Form | Example | Tree |
|---|---|---|---|
| NAME_TYPE | `<Name> is a <Type>` | `Globex is a company` | NameType(name="Globex", type=Company) |
| NAME_TYPE | `the <type> <Name>` | `the customer Alice` | NameType(name="Alice", type=Customer) |
| FACT | `the <property> of <Name> is <value>` | `the credit limit of Globex is $50,000` | Fact(name="Globex", property=creditLimit, value=Money(50000)) |
| FACT | `<Name>'s <property> is <value>` | `Globex's credit limit is $50,000` | Same as above |

### 9.2 StatementKind

```java
public enum StatementKind { CONDITION, FACT, NAME_TYPE }
```

The `ClauseResult.Accepted` result gains a `statementKind()` accessor. For backward compatibility, existing condition shapes return `CONDITION`. New fact and name-type shapes return `FACT` or `NAME_TYPE`.

Facts and conditions may produce the same tree shapes (e.g., both `Clause.State`). The kind marker distinguishes semantic intent — a `Clause.State` tree from a FACT asserts current state; from a CONDITION it tests for it. Consumers must check the marker, not the tree shape alone.

## 10. Admission and the miss path

### 10.1 Miss path flow

```
Statement arrives → StatementMatcher.match()
  ├─ Accepted → done
  ├─ Ambiguous → diagnostic to consumer
  └─ Unmatched → MatchDiagnostic to consumer
       │
       ▼
  External normalisation (outside this module)
  Model produces canonical text + tree
       │
       ▼
  AdmissionStore.admit(entry)
  Entry scoped by (tenant, namespace)
       │
       ▼
  Future occurrences: admission lookup → re-verify → accept
```

### 10.2 AdmissionStore SPI

```java
// In rule-language-api
public interface AdmissionStore {
    Optional<ExactStatementEntry> lookup(String canonicalKey, String tenant, String namespace);
    void admit(ExactStatementEntry entry, String tenant, String namespace);
    void invalidate(String canonicalKey, String tenant, String namespace);
    void remove(String canonicalKey, String tenant, String namespace);
}
```

### 10.3 ExactStatementEntry

```java
// In rule-language-api
public record ExactStatementEntry(
    String canonicalKey,       // "the invoice total is over <MONEY>"
    Clause tree,               // the tree with placeholder values
    StatementKind kind,
    List<PlaceholderSlot> slots // positions and types of literal placeholders
) {
    public record PlaceholderSlot(int position, String type) {} // MONEY, NUMBER, DATE, TEXT, etc.
}
```

Lookup: canonicalize incoming text, replace literals with typed placeholders, exact-match against stored entries. On hit, bind actual literal values into the stored tree.

### 10.4 Regression guard

An admitted exact-statement entry never changes the reading of any other statement. The admission lookup is keyed by the full canonical text with placeholders — it can only match text with identical structure. No generalisation, no pattern matching beyond literal slots.

### 10.5 Re-verification on admission hit

When an admission lookup hits, the stored tree is re-verified against the current verification pipeline (D40 revised). If re-verification fails (because verification rules have been strengthened since the entry was admitted), the entry is invalidated via `AdmissionStore.invalidate()` and matching proceeds to the tiers.

## 11. Diagnostics

### 11.1 MatchDiagnostic

```java
public record MatchDiagnostic(List<TierDiagnostic> tiers) {
    public sealed interface TierDiagnostic {
        record StrictDiagnostic(String nearestShape, List<String> nearestExamples) implements TierDiagnostic {}
        record SchemaDiagnostic(String closestStage, String stoppedBy, List<String> candidates) implements TierDiagnostic {}
        record FlexibleDiagnostic(List<String> unknownWords, String failedStep) implements TierDiagnostic {}
    }
}
```

### 11.2 Diagnostic sources

| Tier | On failure | Information provided |
|---|---|---|
| Strict | No shape matched | Nearest shape by word overlap (existing `NearestShapeFinder`), example lines for the nearest shape |
| Schema | Pre-pass generated candidates but none matched | Which stage got closest, what construct stopped the match, the candidate texts tried |
| Flexible | Word classification or tree generation failed | Which words were UNKNOWN, or which tree generation step had no valid type assignment |

## 12. Slot ambiguity enumeration fix

Prerequisite from work notes: `ClauseChecker` currently takes `parses.get(0)` per slot rather than enumerating all slot parse combinations. This must be fixed before the tier orchestrator can correctly detect ambiguity. The fix enumerates all combinations of slot parses and checks each — accepting only if exactly one produces a distinct normalised tree.

## 13. Experiment harness

### 13.1 Structure

JUnit tests in `rule-language` with TSV sentence and attack sets as test resources.

```
rule-language/src/test/resources/experiment/
  round8-sentences.tsv      # id, model, text, kind (cond|fact)
  round8-attacks.tsv
  round9-sentences.tsv
  round9-attacks.tsv
  round11-sentences.tsv
  round11-attacks.tsv
  new-unseen.tsv            # new set for this sub-project
  new-attacks.tsv           # new blind attack set
```

### 13.2 Test classes

| Class | What it tests |
|---|---|
| `TierCoverageTest` | Coverage per tier on each sentence set, with denominators |
| `AttackSafetyTest` | Wrong-accept rate per tier on each attack set |
| `AdmissionRegressionTest` | No admitted entry changes any other statement's reading |
| `VerificationGateTest` | Each verifier catches its known wrong-accept cases |
| `PrePassStageTest` | Per-stage unit tests for rewrite correctness |
| `AssemblerTest` | Word classification and tree enumeration |

### 13.3 Acceptance criteria (from issue)

- A tier is released only on unseen statements and a blind attack set, judged from the trees by a judge independent of the implementer. In-sample results do not count.
- Strict and schema tiers: no wrong accept on a new blind attack set of at least 200 statements; coverage of unseen conditions from writers given the schema reported with denominators.
- Flexible tier: not enabled until release gate conditions are met (§6.4). Wrong-accept rate under attack reported; release threshold decided from it.
- A failing verification rejects the whole statement; it never leaves another reading accepted.
- An admitted exact-statement entry never changes the reading of any other statement.

## 14. References

- D1–D26 in `research/decisions.md` — foundational decisions from 11 rounds of research
- D27–D39 in `research/decisions.md` — sub-project 2 decisions
- D40–D53 in `wksp/specs/issue-1022-runtime-statement-match/decisions.md` — this sub-project's decisions
- `research/research-report.md` §7, §8, §11 — run-time matching experiments and safety analysis
- `research/experiments-round8.md` through `experiments-round11.md` — detailed experiment write-ups
- `research/exp3/schema-v2.1.md` — the language as authors see it
- `2026-11-30-typed-clauses-and-expressions-design.md` — sub-project 1 spec (foundation)
- `2026-11-30-outline-and-forward-rules-design.md` — sub-project 2 spec (outline, rules, DRL)
- casehubio/platform#1022 — issue
- casehubio/platform#1018 — matcher hardening (complete-match mode and critical-word guards)
- casehubio/qhorus#549 — normative layer adoption (strict tier only)
- Decision review: `~/reviews/casehub-slots/issue-1022-decision-20261203-123938/responses/reviewer-1.md`
