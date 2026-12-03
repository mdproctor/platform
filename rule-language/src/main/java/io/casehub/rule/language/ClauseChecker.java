package io.casehub.rule.language;

import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.Diagnostic;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.TypeDescriptor;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.TreeNormaliser;
import io.casehub.template.registry.MatchingStrategy;
import io.casehub.template.registry.TemplateNamespace;
import io.casehub.template.registry.nlp.svo.SvoMatchingStrategy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The entry point for checking one line of schema-like English.
 * <p>
 * Usage:
 * <pre>{@code
 * // Build once per model
 * ModelDescriptor billing = new ReflectionModelProvider().build("billing", Customer.class);
 * ClauseChecker checker = ClauseChecker.forModel(billing);
 *
 * // Check a clause
 * ClauseResult result = checker.check("the invoice total is over $10,000",
 *                                     billing.type("Invoice"));
 *
 * switch (result) {
 *     case ClauseResult.Accepted a  -> System.out.println("Tree: " + a.tree());
 *     case ClauseResult.Rejected x  -> System.out.println("Rejected: " + x.diagnostic());
 *     case ClauseResult.Ambiguous m -> System.out.println("Ambiguous: " + m.readings().size());
 * }
 * }</pre>
 * <p>
 * The check procedure follows spec §5:
 * <ol>
 *   <li>Pre-tokenise the line.</li>
 *   <li>Apply word-class normalisation.</li>
 *   <li>Ask the registry for every complete match.</li>
 *   <li>Resolve each slot with the phrase resolver.</li>
 *   <li>Bind to tree nodes and type-check.</li>
 *   <li>Normalise and compare. One tree = accepted; none = rejected; 2+ = ambiguous.</li>
 * </ol>
 */
public final class ClauseChecker {

    private static final long MAX_STEPS = 5_000_000L;

    private final ModelDescriptor descriptor;
    private final Lexicon lexicon;
    private final TemplateNamespace namespace;
    private final SvoMatchingStrategy strategy;
    private final MatchingStrategy.Index index;
    private final ClauseRenderer renderer;
    private       boolean        generatingExamples;


    private ClauseChecker(ModelDescriptor descriptor) {
        this.descriptor = descriptor;
        this.lexicon = LexiconBuilder.build(descriptor);
        this.namespace = ClauseShapes.buildNamespace(descriptor, lexicon);
        this.renderer = new ClauseRenderer(descriptor, lexicon);
        this.strategy = new SvoMatchingStrategy();
        // Build the index with a simple tokenizer that splits on spaces
        // (the pre-tokeniser already handles literal protection)
        this.index = strategy.buildIndex(namespace, text -> {
            var tokens = new ArrayList<io.casehub.template.registry.AnnotatedToken>();
            int pos = 0;
            for (String w : text.split("\\s+")) {
                if (!w.isEmpty()) {
                    tokens.add(new io.casehub.template.registry.AnnotatedToken(
                            w, w.toLowerCase(), "NN", pos, pos + w.length()));
                    pos += w.length() + 1;
                }
            }
            return tokens;
        });
    }

    /**
     * Create a checker for the given model descriptor.
     * Builds the lexicon and shape namespace once.
     *
     * @param descriptor the model descriptor
     * @return a reusable clause checker
     */
    public static ClauseChecker forModel(ModelDescriptor descriptor) {
        return new ClauseChecker(descriptor);
    }

    /**
     * Check one line of schema-like English.
     *
     * @param line     the input line (e.g. "the invoice total is over $10,000")
     * @param rootType the type of the root thing in this clause
     * @return accepted (one tree), rejected (no tree), or ambiguous (2+ trees)
     */
    public ClauseResult check(String line, TypeDescriptor rootType) {
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(rootType, "rootType");

        // Step 1: Pre-tokenise
        List<String> tokens = PreTokeniser.tokenise(line);
        if (tokens.isEmpty()) {
            return new ClauseResult.Rejected(new Diagnostic(
                    Diagnostic.Reason.NO_SHAPE_MATCHED, "", null, null, null));
        }

        // Step 2: Word-class normalisation
        List<String> normalised = WordClasses.normalise(tokens);

        // Step 3: Complete-match query
        // Convert our string tokens to AnnotatedTokens for the matcher
        var annotated = new ArrayList<io.casehub.template.registry.AnnotatedToken>();
        int pos       = 0;
        for (String t : normalised) {
            annotated.add(new io.casehub.template.registry.AnnotatedToken(
                    t, t, "NN", pos, pos + t.length()));
            pos += t.length() + 1;
        }

        var matches = strategy.matchAllComplete(index, annotated, true, MAX_STEPS);

        if (matches.matches().isEmpty()) {
            // No shape matched — build a diagnostic
            return new ClauseResult.Rejected(buildDiagnostic(normalised, rootType));
        }

        // Steps 4-5: Resolve each slot, bind to tree, type-check
        List<Clause> allTrees = new ArrayList<>();
        for (var match : matches.matches()) {
            String shapeKey = match.ref().templateName();

            // Collect all parses per slot
            List<String>               slotNames     = new ArrayList<>();
            List<List<ResolvedPhrase>> parsesPerSlot = new ArrayList<>();
            boolean                    allResolved   = true;

            for (var entry : match.slots().entrySet()) {
                String slotName = entry.getKey();
                List<String> slotTokens = entry.getValue().stream()
                                               .map(at -> at.surface())
                                               .toList();

                String role = inferSlotRole(slotName);
                List<ResolvedPhrase> parses = PhraseResolver.resolve(
                        slotTokens, role, rootType, descriptor, lexicon);

                if (parses.isEmpty()) {
                    allResolved = false;
                    break;
                }

                slotNames.add(slotName);
                parsesPerSlot.add(parses);
            }

            if (!allResolved) {continue;}

            // Enumerate all slot parse combinations (Cartesian product)
            List<Map<String, ResolvedPhrase>> combinations = enumerateSlotCombinations(slotNames, parsesPerSlot);

            for (Map<String, ResolvedPhrase> resolvedSlots : combinations) {
                List<Clause> bound = ClauseBinder.bind(shapeKey, resolvedSlots, descriptor);
                allTrees.addAll(bound);
            }
        }

        if (allTrees.isEmpty()) {
            return new ClauseResult.Rejected(buildDiagnostic(normalised, rootType));
        }

        // Step 6: Normalise and deduplicate
        List<Clause> normalised2 = allTrees.stream()
                                           .map(TreeNormaliser::normalise)
                                           .toList();

        Set<Clause> distinct = new LinkedHashSet<>(normalised2);

        if (distinct.size() == 1) {
            Clause tree      = distinct.iterator().next();
            String canonical = renderer.render(tree, rootType);
            return new ClauseResult.Accepted(tree, canonical);
        }

        // Ambiguous: 2+ distinct trees
        List<Clause> readings = new ArrayList<>(distinct);
        List<String> texts = readings.stream()
                                     .map(c -> renderer.render(c, rootType))
                                     .toList();
        return new ClauseResult.Ambiguous(readings, texts);
    }

    public ClauseResult check(String line, TypeDescriptor rootType, boolean generateExamples) {
        this.generatingExamples = !generateExamples;
        try {
            return check(line, rootType);
        } finally {
            this.generatingExamples = false;
        }
    }


    /**
     * Infer the role of a slot from its name, so the phrase resolver
     * knows how to interpret the captured tokens.
     */
    private static String inferSlotRole(String slotName) {
        return switch (slotName) {
            case "property" -> "property";
            case "value", "low", "high" -> "value";
            case "owner" -> "owner";
            case "thing" -> "thing";
            case "things" -> "things";
            case "count-things" -> "count-things";
            case "date" -> "date";
            case "other-date" -> "other-date";
            case "duration" -> "duration";
            case "anchor" -> "anchor";
            case "other-thing" -> "other-thing";
            case "event" -> "event";
            default -> slotName;
        };
    }

    private static final int MAX_SLOT_COMBINATIONS = 256;

    private static List<Map<String, ResolvedPhrase>> enumerateSlotCombinations(
            List<String> slotNames, List<List<ResolvedPhrase>> parsesPerSlot) {
        long total = 1;
        for (List<ResolvedPhrase> parses : parsesPerSlot) {
            total *= parses.size();
            if (total > MAX_SLOT_COMBINATIONS) {break;}
        }
        if (total > MAX_SLOT_COMBINATIONS) {
            // Too many combinations — treat as ambiguous by returning all first-parses
            // plus enough alternatives to signal ambiguity
            Map<String, ResolvedPhrase> first  = new LinkedHashMap<>();
            Map<String, ResolvedPhrase> second = new LinkedHashMap<>();
            for (int i = 0; i < slotNames.size(); i++) {
                first.put(slotNames.get(i), parsesPerSlot.get(i).get(0));
                second.put(slotNames.get(i), parsesPerSlot.get(i).size() > 1
                                             ? parsesPerSlot.get(i).get(1)
                                             : parsesPerSlot.get(i).get(0));
            }
            return List.of(first, second);
        }

        List<Map<String, ResolvedPhrase>> result  = new ArrayList<>();
        int[]                             indices = new int[slotNames.size()];
        while (true) {
            Map<String, ResolvedPhrase> combo = new LinkedHashMap<>();
            for (int i = 0; i < slotNames.size(); i++) {
                combo.put(slotNames.get(i), parsesPerSlot.get(i).get(indices[i]));
            }
            result.add(combo);

            // Advance indices (odometer-style)
            int carry = slotNames.size() - 1;
            while (carry >= 0) {
                indices[carry]++;
                if (indices[carry] < parsesPerSlot.get(carry).size()) {break;}
                indices[carry] = 0;
                carry--;
            }
            if (carry < 0) {break;}
        }
        return result;
    }


    private Diagnostic buildDiagnostic(List<String> tokens, TypeDescriptor rootType) {
        String       text         = String.join(" ", tokens);
        List<String> exampleLines = List.of();
        if (!generatingExamples) {
            exampleLines = generateExamples(text, rootType);
        }

        for (String tok : tokens) {
            if (isKnownWord(tok, rootType)) {continue;}
            String nearest = lexicon.closest(tok);
            return new Diagnostic(Diagnostic.Reason.UNKNOWN_WORD, tok, nearest, null, null, exampleLines);
        }
        return new Diagnostic(Diagnostic.Reason.NO_SHAPE_MATCHED, text, null, null, null, exampleLines);
    }

    private List<String> generateExamples(String text, TypeDescriptor rootType) {
        generatingExamples = true;
        try {
            var shapes   = NearestShapeFinder.find(text, lexicon);
            var examples = new ArrayList<String>();

            int shapesToTry = Math.min(3, shapes.size());
            for (int i = 0; i < shapesToTry && examples.size() < 3; i++) {
                var shape = shapes.get(i);
                for (var typed : NearestShapeFinder.examplesWithTypes(shape.shapeKey(), descriptor, lexicon)) {
                    var result = check(typed.line(), typed.rootType());
                    if (result instanceof ClauseResult.Accepted) {
                        examples.add(typed.line());
                        if (examples.size() >= 3) {break;}
                    }
                }
            }
            return examples;
        } finally {
            generatingExamples = false;
        }
    }


    private boolean isKnownWord(String token, TypeDescriptor rootType) {
        // Articles, critical words
        if (Set.of("the", "a", "an", "is", "not", "has", "had", "have",
                "no", "at", "least", "most", "over", "under", "in",
                "of", "'s", "and", "there", "within", "last", "next",
                "more", "than", "ago", "away", "before", "after",
                "on", "or", "same", "day", "as", "different",
                "exactly", "between", "becomes", "drops", "below",
                "falls", "rises", "above", "other", "occurs").contains(token)) {
            return true;
        }
        // Merged duration tokens: "90 days", "7 hours", etc.
        if (token.contains(" ") && ValueParser.parse(token) != null) {
            return true;
        }
        // Literal values: "$10,000", "500", "15%", etc.
        if (ValueParser.parse(token) != null) {
            return true;
        }
        return lexicon.isKnown(token);
    }
}
