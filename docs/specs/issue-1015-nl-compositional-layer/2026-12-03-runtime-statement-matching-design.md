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

**Out, and where it goes** — each deferred item will have a GitHub issue filed before this spec leaves draft.
- Persistence for `AdmissionStore`: separate module implementing the SPI. Deferred until repetition rates are measured. → **#TBD** (to be filed).
- Waiting consumers (whether a consumer may wait for normalisation for the current occurrence): open decision. → **#TBD** (to be filed).
- Widening automatic admission (the seven further checks from round 8): not a precondition. → **#TBD** (to be filed).
- Rule validation system (range contradictions, tautological conditions, unreachable branches): separate system operating on the same typed trees, not part of NLP matching. D50 notes the integration point. → **#TBD** (to be filed).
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

**Entry point separation.** `StatementMatcher.match(text, rootType, namespace)` is the external API for a single statement text. It handles admission lookup, tier orchestration with short-circuit, and verification. `ItemChecker.check(lines, rootType, lexicon, model)` is the internal entry point for multi-statement items — it handles name/pronoun resolution across lines (§8). StatementMatcher wraps its single text as `List.of(text)` and delegates to ItemChecker for the strict tier. For the schema tier, the PrePassPipeline runs first; if SPLIT produces multiple lines, those lines are passed to ItemChecker as a multi-line item. The VerificationPipeline's `itemContext` parameter is populated from ItemChecker's accumulation of accepted clauses within the item.

```
StatementMatcher.match(text, rootType, namespace):

  1. Admission lookup (O(1))
     ├─ hit → re-verify stored tree against current verification pipeline
     │        ├─ passes → return Accepted(tree, source=ADMITTED)
     │        └─ fails  → invalidate entry, proceed to step 2
     └─ miss → proceed to step 2

  2. Run tiers in priority order, short-circuit on first match
     strict:   ItemChecker → ClauseChecker on original text
       ├─ 1 distinct tree → proceed to step 3 (skip schema/flexible)
       └─ 0 or 2+ → remember best result, continue to schema
     schema:   ItemChecker → PrePassPipeline → ClauseChecker on each candidate
       ├─ 1 distinct tree → proceed to step 3 (skip flexible)
       └─ 0 or 2+ → remember best result, continue to flexible (if configured)
     flexible: ItemChecker → Assembler on original text

  "Best result" across tiers: Ambiguous (2+) beats Unmatched (0).
  If no tier produces exactly 1, the best result is returned.

  Rationale: strict is the highest-confidence tier. If strict matches
  with one tree, schema/flexible cannot improve on it and may introduce
  conflicting readings from rewrites — producing false ambiguity.
  Schema/flexible exist to cover statements that strict cannot match,
  not to second-guess strict's matches.

  2a. After all configured tiers exhausted:
     ├─ 1 distinct tree (from whichever tier) → proceed to step 3
     ├─ any tier produced 2+ trees → Ambiguous(readings from that tier)
     └─ all tiers produced 0 trees → Unmatched(diagnostics from all tiers)

  3. Verify the accepted reading (batch — all verifiers run)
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

### 3.3a MatchResult

`MatchResult` is the return type of `StatementMatcher.match()`. It is distinct from `ClauseResult` (which is the per-line result from `ClauseChecker`): `MatchResult` carries tier provenance, verification results, and structured diagnostics.

```java
public sealed interface MatchResult {
    record Accepted(Clause tree, String canonicalText, StatementKind kind,
                    TierConfig.Tier source, VerificationResult verifications) implements MatchResult {}
    record Rejected(Clause tree, List<VerificationFailure> failures,
                    TierConfig.Tier source) implements MatchResult {}
    record Ambiguous(List<Clause> readings, List<String> readingTexts,
                     TierConfig.Tier source) implements MatchResult {}
    record Unmatched(MatchDiagnostic diagnostic) implements MatchResult {}
}
```

`ItemResult` (return type of `ItemChecker.check()`) is an internal type whose shape is left to implementation. It carries the per-line clause results and accumulated bindings that `StatementMatcher` uses to build `itemContext` for the verification pipeline.

### 3.4 Thread safety

`StatementMatcher`, `ItemChecker`, `PrePassPipeline`, `Assembler`, and `VerificationPipeline` are immutable after construction and safe for concurrent use from virtual threads. No mutable state, no `synchronized` blocks.

`InMemoryAdmissionStore` uses `ConcurrentHashMap` for thread-safe access.

`ClauseChecker` pre-existing defect: the `generatingExamples` boolean (line 61) is a mutable re-entrancy guard that is not thread-safe under concurrent calls. This sub-project resolves it in the StatementMatcher path: all tiers call `ClauseChecker.check()` with example generation disabled (a new `boolean generateExamples` parameter, defaulting to `false`). StatementMatcher has its own diagnostics via `MatchDiagnostic` (§11), which supersedes ClauseChecker's example-based diagnostics. The existing `ScopeWalker` path (rule authoring, single-threaded) continues to use example generation with the default `true` parameter.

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
public interface PrePassStage {
    String name();
    List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model);
}
```

Each stage returns a list of candidate texts. Most stages return either `List.of(rewritten)` (one candidate) or `List.of()` (no rewrite applicable — original passes through). The `name()` method identifies the stage for diagnostics (returned in `PrePassResult.cappedAtStage` and `SchemaDiagnostic.closestStage`).

### 5.2 Pipeline orchestration

```java
public class PrePassPipeline {
    private static final int MAX_CANDIDATES = 64;
    private final List<PrePassStage> stages;

    public record PrePassResult(List<String> candidates, boolean capped, String cappedAtStage) {
        public static PrePassResult of(List<String> candidates) {
            return new PrePassResult(candidates, false, null);
        }
        public static PrePassResult capped(List<String> candidates, String stageName) {
            return new PrePassResult(candidates, true, stageName);
        }
    }

    public PrePassResult run(String input, Lexicon lexicon, ModelDescriptor model) {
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
                    return PrePassResult.capped(candidates, stage.name());
                }
            }
            candidates = next;
        }
        return PrePassResult.of(candidates);
    }
}
```

When the cap is hit, `PrePassResult.capped` is `true` and `cappedAtStage` names the stage that exceeded the limit. This flows into `SchemaDiagnostic` (§11.1) so the diagnostic consumer knows matching was incomplete.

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

Enforcement: `PrePassStageTest` includes a dedicated EQ invariant test. For every registered EQ pair, the test takes a corpus of strict-matching texts, applies the EQ rewrite, re-checks with ClauseChecker, and asserts the normalised tree is identical. This runs as part of the standard test suite — violations are caught before merge.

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
| CRITICAL | Negation, comparators, quantifiers — meaning that the tree structure does not capture | not, over, under, at least, no |
| GLUE | Articles, prepositions, auxiliaries, conjunctions — structural role captured by tree shape | the, a, of, has, is, an |
| UNKNOWN | Not in any category | borrower, remind, schedule |

The CRITICAL/GLUE distinction is about whether the word's contribution is captured by the tree shape. `has` in "has an overdue invoice" is GLUE because the existential meaning comes from the `Exists` tree node, not from the word `has`. `is` in "is overdue" is GLUE because the predication is captured by `State`. `of` in "total of the customer" is GLUE because the relational meaning is captured by `Thing.Nav`. By contrast, `not` is CRITICAL because negation is a separate `Not` wrapper in the tree — the tree shape alone doesn't encode it. The classification follows from the tree grammar, not from a linguistic judgment about whether a word "carries meaning."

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
                                      List<Clause> itemContext, TypeId rootType) {
        List<VerificationFailure> failures = new ArrayList<>();
        failures.addAll(conservationCheck.check(tree, originalText, lexicon));
        failures.addAll(constructionRules.check(tree, model));
        failures.addAll(noInventedThings.check(tree, itemContext, model, rootType));
        failures.addAll(consistencyCheck.check(itemContext, model));
        return failures.isEmpty()
            ? VerificationResult.passed()
            : VerificationResult.failed(failures);
    }
}
```

### 7.2 Conservation check (new implementation)

Every meaning-carrying word in the text must appear **in the tree**, same count, same polarity. Every name in the text must be a name in the tree. UNKNOWN word → reject. Never adds an accept — only removes wrong ones.

**Relationship to existing code.** The existing `ConservationCheck` in `rule-language` is a static utility that compares two strings (`(String original, String rewritten)`) for critical word addition/removal. It does not read trees. This sub-project creates a **new** `TreeConservationCheck` with a different interface: `check(Clause tree, String originalText, Lexicon lexicon)`. The new implementation maps tree nodes back to meaning-carrying words and verifies that every such word in the original text is accounted for in the tree. The existing `ConservationCheck` remains for its pre-pass diagnostic purpose.

**Tree-to-word mapping.** Each tree node type maps to words as follows:

| Tree node | Words mapped |
|---|---|
| `Clause.Compare` | operator word (over, under, at least, at most, is, is not) |
| `Clause.State` | enum value word; negation word if `negated` |
| `Clause.Exists` | quantity word (no, at least N, at most N); relation target-type word |
| `Clause.Not` | negation word (not) |
| `Clause.Between` | "between", "and" |
| `Clause.DateRelation` | temporal operator words (before, after, ago, within, more than) |
| `Clause.Change` | change-kind word (becomes, drops below, rises above) |
| `Clause.SameThing` | "same" or "different"; negation if `negated` |
| `Value.Prop` | property words from `PropertyDescriptor.words()` |
| `Value.Literal` | literal text |
| `Thing.Nav` | relation target-type word |
| `Thing.Named` | name string (literal word in text) |

**Known gaps (from research §8.5).** Words not yet mapped: `in`, `least`, `was`, `while`, `list`, `empty`. Tree operators not yet mapped back: `filters`, `except`, `more_than_after`, `some`. These gaps both hide wrong accepts (a word is in the text but not checked against the tree) and reject right ones (a word is in the text but not in the mapping table, so it's flagged as UNKNOWN). This sub-project closes the word list gaps; tree operator mapping is tracked as a known limitation for iterative closure.

### 7.3 Construction rules (ported from experiments, promoted to gate)

Relation direction, modifier attachment, kind-word after possessive, no self-comparison, indefinite inside negation, naming forms. Source: experiment round 11 FIX rules in `research/exp3/round11/safety-rules.md`. This sub-project ports the experiment code to production and promotes it to a gate.

**Rules being ported (four categories from round 11):**
1. **Direction and attachment** — relation verb direction, modifier attachment to nearest noun, possessive+kind, no self-comparison, indefinite inside negated subject.
2. **Statements only** — every part needs a verb; reject questions/commands/wishes; `has` + past participle rejected unless a fixed change phrase.
3. **Naming** — `Globex is a company`, `the pet Max`, apposition forms, generate-and-test for name bindings.
4. Conservation (CONS) is a separate verifier (§7.2), listed alongside FIX in the experiment for accounting but implemented as `TreeConservationCheck`.

**Known issue: FIX 2.3 wrong accept.** The possessive+kind rule (category 1, item 3: "After a possessive, a type or kind word introduces a new related thing") introduced 1 wrong accept under attack: N148 `Anna's dog is owned by Mark`. D24 status: "construction rules provisional until re-attacked." This sub-project ports the rule as-is; the new blind attack set (§13.3) will re-evaluate it. If the attack set confirms the wrong accept, the rule is tightened before release.

### 7.4 "No invented things" check (new)

A definite reference (`the customer`) with no prior introduction in the item must resolve through exactly one model relation from an already-bound thing. Zero relations → reject. Two or more → reject (ambiguous).

**Root thing is always bound.** Before the check runs, the root type is always in the set of already-bound things. For single-line statements with no `itemContext`, the root is the only bound thing — `the customer` with root type Customer resolves to the root, `the invoice` resolves through `Customer → invoices` (one relation → valid). This holds for both single-line and multi-line items; the root thing does not need a prior introduction.

```java
public class NoInventedThingsCheck {
    public List<VerificationFailure> check(Clause tree,
                                            List<Clause> itemContext,
                                            ModelDescriptor model,
                                            TypeId rootType) {
        // rootType is always in the set of already-bound things.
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

**API change.** `PropertyDescriptor` is a record in `rule-language-api` (the zero-dep API module). Adding `singleValued` changes the canonical constructor and breaks all call sites that construct a `PropertyDescriptor`: `ReflectionModelDescriptorProvider`, `SimpleModelDescriptor`, and test code. The field is `boolean singleValued`, positioned after `enumValues` in the record. The compact constructor enforces the default: `if (!singleValued) { singleValued = valueKind == ValueKind.ENUM; }` — this preserves backward compatibility at the semantic level (the assumption was always implicit; now it's explicit).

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
| NAME_TYPE | `<Name> is a <Type>` | `Globex is a company` | Clause.NameType(name="Globex", type=Company) |
| NAME_TYPE | `the <type> <Name>` | `the customer Alice` | Clause.NameType(name="Alice", type=Customer) |
| FACT | `the <property> of <Name> is <value>` | `the credit limit of Globex is $50,000` | Clause.Compare(Value.Prop(Thing.Named("Globex", Company), creditLimit), EQ, Money(50000)) |
| FACT | `<Name>'s <property> is <value>` | `Globex's credit limit is $50,000` | Same as above |

**Thing sealed interface extension.** Named things in FACT statements are identified by name, not by binding or navigation. The existing `Thing` variants are `Bound`, `Nav`, `Select` — none carry a name string. A new variant represents things identified by name:

```java
record Named(String name, TypeId type) implements Thing {}
```

This is a cross-cutting change. Every exhaustive switch on `Thing` must be updated:

| Site | Module | Handling of Named |
|---|---|---|
| `ClauseRenderer.renderThing()` | `rule-language` | Render as the name string (e.g., `"Globex"`) |
| `MvelFilterCompiler` (thing compilation) | `rule-language` | Throw `NotCompilable` — named things in MVEL filters not supported |

**FACT trees use existing `Value.Prop`.** A fact like `the credit limit of Globex is $50,000` produces `Value.Prop(Thing.Named("Globex", Company), creditLimit)`. This reuses the existing `Value.Prop(Thing thing, MemberId property)` pattern — no new `Value` variant is needed. The `Thing.Named` variant slots into `Value.Prop` naturally because a named thing IS a thing, just identified by name instead of by binding.

The §7.2 `TreeConservationCheck` tree-to-word mapping table must include `Thing.Named`: the name string maps to a LITERAL-class word in the original text.

**Clause sealed interface extension.** `NameType` is a new variant of the `Clause` sealed interface:

```java
record NameType(String name, TypeId type) implements Clause {}
```

This is a cross-cutting change. The existing `Clause` variants are: `Compare`, `Between`, `State`, `Exists`, `SameThing`, `DateRelation`, `Change`, `Not`. Every exhaustive switch on `Clause` must be updated:

| Site | Module | Handling of NameType |
|---|---|---|
| `TreeNormaliser.normalise()` | `rule-language-api` | Identity — no normalisation needed |
| `ClauseRenderer.renderClause()` | `rule-language` | Render as `"<name> is a <type>"` |
| `MvelFilterCompiler.compileClause()` | `rule-language` | Throw `NotCompilable` — NameType is not a filter |

Non-exhaustive sites (`ScopeWalker.registerIntroductions()`, `DrlPlanner`) handle NameType implicitly as a no-op — correct, since NameType is a declaration, not a condition or rule element.

**FACT statements reuse existing `Clause` variants.** A fact like `the credit limit of Globex is $50,000` produces a `Clause.Compare` tree with the named thing's property as the left-hand value and the asserted value on the right. The `StatementKind.FACT` marker distinguishes semantic intent — a `Compare` from a FACT asserts state; from a CONDITION it tests for it. No new `Fact` variant is needed.

### 9.2 StatementKind

```java
public enum StatementKind { CONDITION, FACT, NAME_TYPE }
```

**API change.** `ClauseResult.Accepted` is a record in `rule-language-api` with 2 components: `Clause tree` and `String canonicalText`. Adding `StatementKind kind` as a third component changes the canonical constructor and breaks every call site that constructs an `Accepted`. The field is `StatementKind kind`, positioned after `canonicalText`. The compact constructor default: `if (kind == null) { kind = StatementKind.CONDITION; }` — existing condition shapes get `CONDITION` without requiring callers to change until they handle facts or name-types.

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

**Semantic distinction.** `invalidate` marks an entry as stale — the entry is retained for diagnostics, but `lookup` skips it. Used when re-verification fails (§10.5) or the model changes (§10.6). `remove` deletes the entry entirely — used for administrative cleanup or when an entry is known to be incorrect. The distinction matters for SPI implementors: `invalidate` preserves history; `remove` erases it.

### 10.3 ExactStatementEntry

```java
// In rule-language-api
public record ExactStatementEntry(
    String canonicalKey,       // "the invoice total is over <MONEY>"
    Clause tree,               // the tree with placeholder values
    StatementKind kind,
    List<PlaceholderSlot> slots, // positions and types of literal placeholders
    String modelVersion        // model version at admission time
) {
    public record PlaceholderSlot(int position, String type) {} // MONEY, NUMBER, DATE, TEXT, etc.
}
```

Lookup: canonicalize incoming text, replace literals with typed placeholders, exact-match against stored entries. On hit, bind actual literal values into the stored tree.

**Serialization constraint.** `ExactStatementEntry` embeds a `Clause tree`. For the in-memory default, this is trivial. Future persistence modules implementing the `AdmissionStore` SPI must serialize the entire `Clause` tree. Adding new `Clause` variants (e.g., `NameType`) requires forward-compatible serialization — the persistence module must handle unknown variants gracefully (reject or ignore). The serialization format is out of scope for this sub-project but is a known constraint on the API.

### 10.4 Regression guard

An admitted exact-statement entry never changes the reading of any other statement. The admission lookup is keyed by the full canonical text with placeholders — it can only match text with identical structure. No generalisation, no pattern matching beyond literal slots.

### 10.5 Re-verification on admission hit

When an admission lookup hits, the stored tree is re-verified against the current verification pipeline (D40 revised). If re-verification fails (because verification rules have been strengthened since the entry was admitted), the entry is invalidated via `AdmissionStore.invalidate()` and matching proceeds to the tiers.

**Anti-cycling guard.** When an invalidated entry exists for a canonical key and the miss path produces the same canonical key with the same tree (same normalised structure), `admit()` is a no-op — the entry is not re-admitted. This prevents the cycle: invalidate → tiers miss → external normalisation produces same tree → re-admit → next occurrence re-verifies → fails → invalidate again. A re-admission is accepted only if the tree differs from the previously invalidated one (the external normaliser produced a different reading) or if the verification pipeline has changed since the invalidation.

### 10.6 Model change

When the model changes (types renamed, relations added/removed, enum values changed), the `modelVersion` stored in each `ExactStatementEntry` no longer matches the current model version. `StatementMatcher` performs the model version check after `lookup()` returns: if the entry's `modelVersion` does not match the current model version, the entry is treated as stale — `StatementMatcher` calls `invalidate()` on the entry and proceeds to the tiers. This keeps the `AdmissionStore` SPI generic (no model version parameter on `lookup()`) and centralises the version check in the orchestrator where the current model version is already known.

## 11. Diagnostics

### 11.1 MatchDiagnostic

```java
public record MatchDiagnostic(List<TierDiagnostic> tiers) {
    public sealed interface TierDiagnostic {
        record StrictDiagnostic(String nearestShape, List<String> nearestExamples) implements TierDiagnostic {}
        record SchemaDiagnostic(String closestStage, String stoppedBy, List<String> candidates,
                                boolean candidateCapped, String cappedAtStage) implements TierDiagnostic {}
        record FlexibleDiagnostic(List<String> unknownWords, String failedStep) implements TierDiagnostic {}
    }
}
```

`SchemaDiagnostic.candidateCapped` and `cappedAtStage` are populated from `PrePassResult` (§5.2). When `true`, the diagnostic consumer knows the pre-pass was incomplete — some stages were skipped due to the candidate cap.

### 11.2 Diagnostic sources

| Tier | On failure | Information provided |
|---|---|---|
| Strict | No shape matched | Nearest shape by word overlap (existing `NearestShapeFinder`), example lines for the nearest shape |
| Schema | Pre-pass generated candidates but none matched | Which stage got closest, what construct stopped the match, the candidate texts tried |
| Flexible | Word classification or tree generation failed | Which words were UNKNOWN, or which tree generation step had no valid type assignment |

## 12. Slot ambiguity enumeration fix

Prerequisite from work notes: `ClauseChecker` currently takes `parses.get(0)` per slot rather than enumerating all slot parse combinations. This must be fixed before the tier orchestrator can correctly detect ambiguity. The fix enumerates all combinations of slot parses and checks each — accepting only if exactly one produces a distinct normalised tree.

**Combinatorial bound.** With N slots each having M parses, full enumeration produces M^N combinations. The mean of 4.1 readings per item (§8.3) suggests this is usually small, but under full enumeration the max could exceed the old `get(0)` baseline of 44. A `MAX_SLOT_COMBINATIONS = 256` cap limits the enumeration. If a shape produces more than 256 slot combinations, it is treated as ambiguous (too many readings to disambiguate) and reported with a diagnostic: "slot combination limit exceeded — N slots × M parses". This cap is independent of the assembler's `MAX_TREES = 1000` and the pre-pass's `MAX_CANDIDATES = 64`.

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
