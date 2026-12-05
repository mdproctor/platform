---
layout: post
title: "One Token, Two Literals"
date: 2026-12-05
entry_type: note
subtype: diary
projects: [casehubio/platform]
tags: [template-registry, nlp, matching, critical-words, phrase-matching]
---

# One Token, Two Literals

The CriticalWordTable was built in the last session — equivalences ("greater than" ↔ "more than"), contractions ("isn't" → "is not"), verb forms ("approve" → "approves"). It was tested standalone. It was not wired into the matching pipeline. Today was supposed to be simple wiring.

It wasn't.

The matcher compares tokens one at a time. Pattern element "is" against input token "isn't" — that's one comparison. `CriticalWordTable.matches("is", "isn't")` returns false, correctly. The contraction maps "isn't" to "is not", but "is not" doesn't equal "is". The equivalence is at phrase level; the comparison is at token level. The same problem hits multi-word equivalences: "greater" vs "more" are not equivalent words. "Greater than" vs "more than" are equivalent phrases.

## Phrase Lookahead

The fix is a lookahead in `alignAll()` — the recursive alignment engine. When a single-token match fails in SURFACE mode, `tryPhraseMatch` collects consecutive literal elements from the pattern (up to 4) and tries each phrase length against each input token span:

- Pattern "is" + "not" forms phrase "is not". Input "isn't" is 1 token. `matches("is not", "isn't")` returns true via contraction.
- Pattern "greater" + "than" forms phrase "greater than". Input "over" is 1 token. `matches("greater than", "over")` returns true via equivalence.

![Phrase matching flow — contraction and equivalence paths](images/phrase-matching-flow.svg)

The lookahead adds branching to the recursive search, but it's bounded: MAX_PHRASE_LEN is 4, only consecutive literals in the same optional group are collected, and we only enter the phrase path when the single-token match has already failed.

## The Pruning Bound

The first implementation passed all the unit tests I wrote in isolation, then failed the two interesting cases: contractions and multi-word equivalences.

The problem was upstream. `alignAll()` pre-computes `requiredAfter[i]` — the number of required elements from position i onward. At the top of each recursion: if `tokens.size() - ti < requiredAfter[ei]`, prune the branch. With 5 required elements and 4 input tokens, the entire match is rejected before the phrase matching even gets a chance.

The fix: `computeMinTokensAfter()`. Where consecutive required literals appear, they can be satisfied by fewer tokens via phrase matching. A group of K consecutive literals needs at least 1 token, not K. The pruning bound stays effective for non-literal sequences while allowing phrase matches through.

```java
if (criticalWords != null
    && elements.get(i).kind == ElementKind.LITERAL
    && i + 1 < n
    && !elements.get(i + 1).optional
    && elements.get(i + 1).kind == ElementKind.LITERAL
    && optionalGroup[i] == optionalGroup[i + 1]) {
    result[i] = result[i + 1]; // don't add +1; share with next literal
} else {
    result[i] = result[i + 1] + 1;
}
```

## The Normative Probe at Scale

The second piece of work expanded the normative probe acceptance test from 23 to 118 sentences. The original probe ran 100 sentences against the two governance templates and found 17 wrong matches. The guards built last session (ClauseBoundaryFilter, complete-match mode) catch most of those — conditions with conjunctions, trailing contradictions with "actually" or "however", verb-after-noun patterns.

What the guards don't catch: slot swallowing through the CLAUSE slot. "I do not approve this design" structurally fits the pattern — "do not approve" lands in the decision slot, "design" in the subject slot, all tokens consumed, no clause boundary triggered. The CLAUSE slot's greediness lets negation, modality, tense, and wrong verbs through because the enum constraint isn't enforced during complete-match alignment.

The expanded test documents this explicitly. Three tiers: 59 sentences correctly rejected, 27 correctly accepted, 32 that match due to slot swallowing. The swallowing tier is marked with a migration note — when enum constraints are enforced in complete-match mode, those 32 move to the rejection tier. The test captures both what the system does right and where the boundary sits.
