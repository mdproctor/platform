package io.casehub.rule.language.verification;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.tree.ChangeKind;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.DateOp;
import io.casehub.rule.language.api.tree.Op;
import io.casehub.rule.language.api.tree.Quantity;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class TreeConservationCheck {

    private static final Set<String> CRITICAL_WORDS = Set.of(
            "not", "no", "never", "none", "without",
            "over", "under", "at", "least", "most", "exactly", "between",
            "before", "after", "within", "ago",
            "drops", "falls", "rises", "becomes",
            "and", "or", "same", "different"
    );

    private static final Set<String> GLUE_WORDS = Set.of(
            "the", "a", "an", "is", "are", "has", "have", "of", "than", "to",
            "its", "their", "with", "that", "which", "in", "on", "for", "was"
    );

    private TreeConservationCheck() {}

    public static List<VerificationFailure> check(Clause tree, String originalText, Lexicon lexicon) {
        List<String> originalWords = tokenize(originalText);
        Set<String> treeWords = collectTreeWords(tree);

        List<VerificationFailure> failures = new ArrayList<>();

        for (String word : originalWords) {
            String lower = word.toLowerCase();
            if (GLUE_WORDS.contains(lower)) continue;
            if (lexicon.isKnown(lower)) continue;
            if (treeWords.contains(lower)) continue;

            if (CRITICAL_WORDS.contains(lower)) {
                if (!treeWords.contains(lower)) {
                    failures.add(new VerificationFailure("conservation",
                            "Critical word '" + lower + "' in text but not in tree"));
                }
            }
        }

        for (String treeWord : treeWords) {
            if (CRITICAL_WORDS.contains(treeWord) && !containsWord(originalWords, treeWord)) {
                failures.add(new VerificationFailure("conservation",
                        "Critical word '" + treeWord + "' in tree but not in text"));
            }
        }

        return failures;
    }

    private static Set<String> collectTreeWords(Clause clause) {
        Set<String> words = new LinkedHashSet<>();
        collectClauseWords(clause, words);
        return words;
    }

    private static void collectClauseWords(Clause clause, Set<String> words) {
        switch (clause) {
            case Clause.Compare c -> {
                words.add(opWord(c.op()));
                if (c.op() == Op.GE) { words.add("at"); words.add("least"); }
                if (c.op() == Op.LE) { words.add("at"); words.add("most"); }
                collectValueWords(c.left(), words);
                collectValueWords(c.right(), words);
            }
            case Clause.Between b -> {
                words.add("between");
                words.add("and");
                collectValueWords(b.value(), words);
                collectValueWords(b.low(), words);
                collectValueWords(b.high(), words);
            }
            case Clause.State s -> {
                words.add(s.value().constant().toLowerCase());
                if (s.negated()) words.add("not");
            }
            case Clause.Exists e -> {
                collectQuantityWords(e.quantity(), words);
                collectThingWords(e.owner(), words);
            }
            case Clause.SameThing st -> {
                words.add(st.negated() ? "different" : "same");
                collectThingWords(st.a(), words);
                collectThingWords(st.b(), words);
            }
            case Clause.DateRelation d -> {
                collectDateOpWords(d.op(), words);
                collectValueWords(d.date(), words);
                if (d.other() != null) collectValueWords(d.other(), words);
            }
            case Clause.Change ch -> {
                collectChangeWords(ch.kind(), words);
                collectThingWords(ch.thing(), words);
            }
            case Clause.Not n -> {
                words.add("not");
                collectClauseWords(n.clause(), words);
            }
            case Clause.NameType nt -> {
                words.add(nt.name().toLowerCase());
            }
        }
    }

    private static void collectValueWords(Value value, Set<String> words) {
        switch (value) {
            case Value.Prop p -> collectThingWords(p.thing(), words);
            case Value.Literal l -> {}
            case Value.Aggregate a -> collectThingWords(a.owner(), words);
            case Value.Times t -> collectValueWords(t.operand(), words);
        }
    }

    private static void collectThingWords(Thing thing, Set<String> words) {
        switch (thing) {
            case Thing.Bound b -> {}
            case Thing.Nav n -> collectThingWords(n.from(), words);
            case Thing.Select s -> collectThingWords(s.owner(), words);
            case Thing.Named n -> words.add(n.name().toLowerCase());
        }
    }

    private static void collectQuantityWords(Quantity q, Set<String> words) {
        if (q instanceof Quantity.None || (q instanceof Quantity.Exactly ex && ex.n() == 0)) {
            words.add("no");
        } else if (q instanceof Quantity.AtLeast) {
            words.add("at");
            words.add("least");
        } else if (q instanceof Quantity.AtMost) {
            words.add("at");
            words.add("most");
        } else if (q instanceof Quantity.Exactly) {
            words.add("exactly");
        }
    }

    private static void collectDateOpWords(DateOp op, Set<String> words) {
        switch (op) {
            case BEFORE -> words.add("before");
            case AFTER -> words.add("after");
            case ON_OR_BEFORE -> {
                words.add("on");
                words.add("before");
            }
            case ON_OR_AFTER -> {
                words.add("on");
                words.add("after");
            }
            case SAME_DAY -> words.add("same");
            case WITHIN_OF, WITHIN_AFTER, WITHIN_BEFORE, WITHIN_LAST, WITHIN_NEXT -> words.add("within");
            case MORE_THAN_BEFORE -> {
                words.add("more");
                words.add("than");
                words.add("before");
            }
            case MORE_THAN_AFTER -> {
                words.add("more");
                words.add("than");
                words.add("after");
            }
            case MORE_THAN_AGO -> {
                words.add("more");
                words.add("than");
                words.add("ago");
            }
            case MORE_THAN_AWAY -> {
                words.add("more");
                words.add("than");
            }
        }
    }

    private static void collectChangeWords(ChangeKind kind, Set<String> words) {
        switch (kind) {
            case BECOMES -> words.add("becomes");
            case DROPS_BELOW -> {
                words.add("drops");
                words.add("below");
            }
            case RISES_ABOVE -> {
                words.add("rises");
                words.add("above");
            }
        }
    }

    private static String opWord(Op op) {
        return switch (op) {
            case GT -> "over";
            case LT -> "under";
            case GE -> "least";
            case LE -> "most";
            case EQ -> "is";
            case NE -> "not";
        };
    }

    private static List<String> tokenize(String text) {
        return Arrays.stream(text.toLowerCase()
                        .replaceAll("[,.]", "")
                        .split("\\s+"))
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static boolean containsWord(List<String> words, String target) {
        return words.stream().anyMatch(w -> w.equalsIgnoreCase(target));
    }
}
