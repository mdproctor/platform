package io.casehub.template.registry.llm;

import io.casehub.neocortex.inference.DenseEmbedder;
import io.casehub.neocortex.inference.tasks.NliClassifier;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.AdaptiveFallbackMatcher;
import io.casehub.template.registry.AnnotatedToken;
import io.casehub.template.registry.CandidateOutcome;
import io.casehub.template.registry.CandidateTrace;
import io.casehub.template.registry.ClassificationResult;
import io.casehub.template.registry.CollisionDetector;
import io.casehub.template.registry.ElementTrace;
import io.casehub.template.registry.LanguageFamilyRegistry;
import io.casehub.template.registry.MatchTrace;
import io.casehub.template.registry.MatchTraceResult;
import io.casehub.template.registry.MatchingStrategy;
import io.casehub.template.registry.NamespaceMatchConfig;
import io.casehub.template.registry.NlpTokenizer;
import io.casehub.template.registry.NlpTokenizerFactory;
import io.casehub.template.registry.TemplateCandidate;
import io.casehub.template.registry.TemplateDefinition;
import io.casehub.template.registry.TemplateFormatHelper;
import io.casehub.template.registry.TemplateMatch;
import io.casehub.template.registry.TemplateNamespace;
import io.casehub.template.registry.nlp.NlpTemplateRegistry;
import io.casehub.template.registry.nlp.svo.LemmatisedKeywordFilter;
import io.casehub.template.registry.nlp.svo.NlpTemplateCompiler;
import io.casehub.template.registry.nlp.svo.StructuralMatcher;
import io.casehub.template.registry.nlp.svo.SvoStopWords;
import io.casehub.yaml.core.resolver.VariableConstraint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AdaptiveTemplateRegistry extends NlpTemplateRegistry {

    private static final Logger LOG = Logger.getLogger(
            AdaptiveTemplateRegistry.class.getName());
    private static final double SYNONYM_LEARNING_THRESHOLD = 0.7;
    private static final double DEFAULT_AFFINITY_THRESHOLD = 0.3;
    private static final java.util.regex.Pattern HYPOTHESIS_VAR = java.util.regex.Pattern.compile("\\$\\{([^}]+)}");
    private static final java.util.regex.Pattern HYPOTHESIS_OPTIONAL = java.util.regex.Pattern.compile("\\[([^\\]]*)\\]");
    private static final double DEFAULT_ENTAILMENT_THRESHOLD = 0.5;

    private final NlpTokenizerFactory                                        tokenizerFactory;
    private final double                                                     localScoreThreshold;
    private final double                                                     affinityThreshold;
    private final AdaptiveFallbackMatcher                                    fallbackMatcher;
    private final double                                                     autoThreshold;
    private final double                                                     confirmThreshold;
    private final ClassificationCache                                        classificationCache;
    private final DenseEmbedder                                             denseEmbedder;
    private final double                                                     embeddingSimilarityThreshold;
    private final ConcurrentMap<String, NlpTemplateCompiler.CompiledNlpTemplate> nlpCompiled = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, NlpTokenizer>                        namespaceTokenizers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, io.casehub.platform.api.nlp.TextNormaliser> namespaceNormalisers = new ConcurrentHashMap<>();

    private final ConcurrentMap<String, float[]>                             templateEmbeddings = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, ConcurrentMap<String, Set<String>>>  synonyms           = new ConcurrentHashMap<>();
    private final VariationCorpusRegistry                                     corpusRegistry;
    private final java.util.concurrent.ExecutorService                       executor;
    private final NliClassifier                                              nliClassifier;
    private final double                                                     entailmentThreshold;
    private final ConcurrentMap<String, List<String>>                        nliHypotheses      = new ConcurrentHashMap<>();
    private final io.casehub.template.registry.TemplateStore                 templateStore;


    public AdaptiveTemplateRegistry(NlpTokenizerFactory tokenizerFactory,
                                    LanguageFamilyRegistry familyRegistry,
                                    Map<String, MatchingStrategy> strategies,
                                    double scoreThreshold,
                                    AdaptiveFallbackMatcher fallbackMatcher,
                                    double confirmThreshold,
                                    ClassificationCache classificationCache) {
        this(tokenizerFactory, familyRegistry, strategies, scoreThreshold,
             fallbackMatcher, confirmThreshold, classificationCache, null, 0.5, null);
    }


    public AdaptiveTemplateRegistry(NlpTokenizerFactory tokenizerFactory,
                                    LanguageFamilyRegistry familyRegistry,
                                    Map<String, MatchingStrategy> strategies,
                                    double scoreThreshold,
                                    AdaptiveFallbackMatcher fallbackMatcher,
                                    double confirmThreshold,
                                    ClassificationCache classificationCache,
                                    DenseEmbedder denseEmbedder,
                                    double embeddingSimilarityThreshold) {
        this(tokenizerFactory, familyRegistry, strategies, scoreThreshold,
             fallbackMatcher, confirmThreshold, classificationCache,
             denseEmbedder, embeddingSimilarityThreshold, null);
    }

    public AdaptiveTemplateRegistry(NlpTokenizerFactory tokenizerFactory,
                                    LanguageFamilyRegistry familyRegistry,
                                    Map<String, MatchingStrategy> strategies,
                                    double scoreThreshold,
                                    AdaptiveFallbackMatcher fallbackMatcher,
                                    double confirmThreshold,
                                    ClassificationCache classificationCache,
                                    DenseEmbedder denseEmbedder,
                                    double embeddingSimilarityThreshold,
                                    io.casehub.template.registry.MessageFormatResolver resolver) {
        this(tokenizerFactory, familyRegistry, strategies, scoreThreshold,
             fallbackMatcher, confirmThreshold, classificationCache,
             denseEmbedder, embeddingSimilarityThreshold, resolver, null, null);
    }

    public AdaptiveTemplateRegistry(NlpTokenizerFactory tokenizerFactory,
                                    LanguageFamilyRegistry familyRegistry,
                                    Map<String, MatchingStrategy> strategies,
                                    double scoreThreshold,
                                    AdaptiveFallbackMatcher fallbackMatcher,
                                    double confirmThreshold,
                                    ClassificationCache classificationCache,
                                    DenseEmbedder denseEmbedder,
                                    double embeddingSimilarityThreshold,
                                    io.casehub.template.registry.MessageFormatResolver resolver,
                                    VariationCorpusRegistry corpusRegistry,
                                    java.util.concurrent.ExecutorService executor) {
        this(tokenizerFactory, familyRegistry, strategies, scoreThreshold,
             fallbackMatcher, confirmThreshold, classificationCache,
             denseEmbedder, embeddingSimilarityThreshold, resolver,
             corpusRegistry, executor, null, DEFAULT_ENTAILMENT_THRESHOLD);
    }

    public AdaptiveTemplateRegistry(NlpTokenizerFactory tokenizerFactory,
                                    LanguageFamilyRegistry familyRegistry,
                                    Map<String, MatchingStrategy> strategies,
                                    double scoreThreshold,
                                    AdaptiveFallbackMatcher fallbackMatcher,
                                    double confirmThreshold,
                                    ClassificationCache classificationCache,
                                    DenseEmbedder denseEmbedder,
                                    double embeddingSimilarityThreshold,
                                    io.casehub.template.registry.MessageFormatResolver resolver,
                                    VariationCorpusRegistry corpusRegistry,
                                    java.util.concurrent.ExecutorService executor,
                                    NliClassifier nliClassifier,
                                    double entailmentThreshold) {
        super(tokenizerFactory, familyRegistry, strategies, scoreThreshold, resolver);
        this.tokenizerFactory             = tokenizerFactory;
        this.localScoreThreshold          = scoreThreshold;
        this.affinityThreshold            = DEFAULT_AFFINITY_THRESHOLD;
        this.fallbackMatcher              = fallbackMatcher;
        this.autoThreshold                = Math.max(confirmThreshold, 0.95);
        this.confirmThreshold             = confirmThreshold;
        this.classificationCache          = classificationCache;
        this.denseEmbedder                = denseEmbedder;
        this.embeddingSimilarityThreshold = embeddingSimilarityThreshold;
        this.corpusRegistry               = corpusRegistry;
        this.executor                     = executor;
        this.nliClassifier                = nliClassifier;
        this.entailmentThreshold          = entailmentThreshold;
        this.templateStore                = io.casehub.template.registry.TemplateStore.noOp();
    }

    public AdaptiveTemplateRegistry(NlpTokenizerFactory tokenizerFactory,
                                    LanguageFamilyRegistry familyRegistry,
                                    Map<String, MatchingStrategy> strategies,
                                    double scoreThreshold,
                                    AdaptiveFallbackMatcher fallbackMatcher,
                                    double confirmThreshold,
                                    ClassificationCache classificationCache,
                                    DenseEmbedder denseEmbedder,
                                    double embeddingSimilarityThreshold,
                                    io.casehub.template.registry.MessageFormatResolver resolver,
                                    VariationCorpusRegistry corpusRegistry,
                                    java.util.concurrent.ExecutorService executor,
                                    NliClassifier nliClassifier,
                                    double entailmentThreshold,
                                    io.casehub.template.registry.TemplateStore templateStore) {
        super(tokenizerFactory, familyRegistry, strategies, scoreThreshold, resolver);
        this.tokenizerFactory             = tokenizerFactory;
        this.localScoreThreshold          = scoreThreshold;
        this.affinityThreshold            = DEFAULT_AFFINITY_THRESHOLD;
        this.fallbackMatcher              = fallbackMatcher;
        this.autoThreshold                = Math.max(confirmThreshold, 0.95);
        this.confirmThreshold             = confirmThreshold;
        this.classificationCache          = classificationCache;
        this.denseEmbedder                = denseEmbedder;
        this.embeddingSimilarityThreshold = embeddingSimilarityThreshold;
        this.corpusRegistry               = corpusRegistry;
        this.executor                     = executor;
        this.nliClassifier                = nliClassifier;
        this.entailmentThreshold          = entailmentThreshold;
        this.templateStore                = templateStore != null ? templateStore : io.casehub.template.registry.TemplateStore.noOp();
    }


    private void asyncStore(Runnable task) {
        if (executor != null) {
            executor.execute(task);
        } else {
            task.run();
        }
    }


    @Override
    public void register(TemplateNamespace namespace) {
        super.register(namespace);
        compileAndStore(namespace);
        computeTemplateEmbeddings(namespace);
        if (corpusRegistry != null) {
            corpusRegistry.resolve(namespace.name()).ifPresent(corpus -> {
                for (var lt : templateStore.loadAll(namespace.name())) {
                    corpus.registerTemplate(lt.canonical(), lt.pattern(), lt.fieldTypes());
                }
                for (String templateName : corpus.allCanonicals()) {
                    for (String variation : corpus.variationsOf(templateName)) {
                        registerLearnedVariation(namespace.name(), templateName, variation);
                    }
                    for (String templatePattern : corpus.allTemplates(templateName)) {
                        registerLearnedVariation(namespace.name(), templateName, templatePattern);
                    }
                }
            });
            corpusRegistry.resolve(namespace.name() + ":synonyms").ifPresent(corpus -> {
                var namespaceSynonyms = synonyms.computeIfAbsent(namespace.name(),
                                                                 k -> new ConcurrentHashMap<>());
                for (String keyword : corpus.allCanonicals()) {
                    namespaceSynonyms.computeIfAbsent(keyword,
                                                      k -> ConcurrentHashMap.newKeySet())
                                     .addAll(corpus.variationsOf(keyword));
                }
            });
        }
    }

    @Override
    public void deregister(String namespaceName) {
        templateEmbeddings.keySet().removeIf(k -> k.startsWith(namespaceName + ":"));
        nlpCompiled.keySet().removeIf(k -> k.startsWith(namespaceName + ":"));
        nliHypotheses.keySet().removeIf(k -> k.startsWith(namespaceName + ":"));
        namespaceTokenizers.remove(namespaceName);
        synonyms.remove(namespaceName);
        super.deregister(namespaceName);
        if (corpusRegistry != null) {
            asyncStore(() -> {
                corpusRegistry.deregister(namespaceName);
                corpusRegistry.deregister(namespaceName + ":synonyms");
                corpusRegistry.deregister(namespaceName + ":rejections");
                corpusRegistry.deregister(namespaceName + ":transferred");
            });
        }
    }

    @Override
    public void replaceOrRegister(TemplateNamespace namespace) {
        super.replaceOrRegister(namespace);
        nlpCompiled.keySet().removeIf(k -> k.startsWith(namespace.name() + ":"));
        nliHypotheses.keySet().removeIf(k -> k.startsWith(namespace.name() + ":"));
        compileAndStore(namespace);
        templateEmbeddings.keySet().removeIf(k -> k.startsWith(namespace.name() + ":"));
        computeTemplateEmbeddings(namespace);
        synonyms.remove(namespace.name());
        classificationCache.invalidateNamespace(namespace.name());
        if (corpusRegistry != null) {
            asyncStore(() -> {
                corpusRegistry.resolve(namespace.name()).ifPresent(corpus ->
                    Set.copyOf(corpus.allCanonicals()).forEach(corpus::removeCanonical));
                corpusRegistry.resolve(namespace.name() + ":synonyms").ifPresent(corpus ->
                    Set.copyOf(corpus.allCanonicals()).forEach(corpus::removeCanonical));
            });
        }
    }

    private void compileAndStore(TemplateNamespace namespace) {
        String       lang      = namespace.language() != null ? namespace.language() : "en";
        NlpTokenizer tokenizer = tokenizerFactory.create(lang);
        namespaceTokenizers.put(namespace.name(), tokenizer);
        io.casehub.platform.api.nlp.TextNormaliser normaliser = new io.casehub.template.registry.nlp.svo.LemmaTextNormaliser(tokenizer);
        namespaceNormalisers.put(namespace.name(), normaliser);
        Set<String> stopWords = SvoStopWords.forLanguage(lang);
        for (TemplateDefinition def : namespace.templates().values()) {
            String key = namespace.name() + ":" + def.name();
            nlpCompiled.put(key, NlpTemplateCompiler.compile(def, tokenizer, normaliser, stopWords));
            if (nliClassifier != null) {
                List<String> hypotheses = new ArrayList<>();
                for (String pattern : def.patterns()) {
                    hypotheses.add(computeHypothesis(pattern));
                }
                nliHypotheses.put(key, List.copyOf(hypotheses));
            }
        }
    }

    static String computeHypothesis(String pattern) {
        String h = HYPOTHESIS_VAR.matcher(pattern).replaceAll("$1");
        h = HYPOTHESIS_OPTIONAL.matcher(h).replaceAll("$1");
        return h.trim().replaceAll("\\s+", " ");
    }

    private boolean computePassesPreFilter(String input, String templateKey, int patternIndex,
                                           Set<String> keywords,
                                           io.casehub.platform.api.nlp.NormalisedText normalised,
                                           ConcurrentMap<String, Set<String>> namespaceSynonyms) {
        if (nliClassifier != null) {
            List<String> hypotheses = nliHypotheses.get(templateKey);
            if (hypotheses != null && patternIndex < hypotheses.size()) {
                String hypothesis = hypotheses.get(patternIndex);
                if (hypothesis != null && !hypothesis.isBlank()) {
                    try {
                        return nliClassifier.classify(input, hypothesis).entailment() >= entailmentThreshold;
                    } catch (Exception e) {
                        LOG.log(Level.WARNING, "NLI classification failed, falling back to keywords", e);
                    }
                }
            }
        }
        double affinity = namespaceSynonyms != null
                ? LemmatisedKeywordFilter.affinity(keywords, normalised, namespaceSynonyms)
                : LemmatisedKeywordFilter.affinity(keywords, normalised);
        return affinity >= affinityThreshold || keywords.isEmpty();
    }

    private NlpTokenizer tokenizerFor(String namespaceName) {
        NlpTokenizer tok = namespaceTokenizers.get(namespaceName);
        return tok != null ? tok : tokenizerFactory.create("en");
    }

    private Set<String> stopWordsFor(TemplateNamespace ns) {
        String lang = ns.language() != null ? ns.language() : "en";
        return SvoStopWords.forLanguage(lang);
    }

    @Override
    protected TemplateMatch matchInNamespace(String namespaceName,
                                             TemplateNamespace ns,
                                             String input,
                                             Snapshot snap) {
        TemplateMatch regexResult = super.matchInNamespace(namespaceName, ns, input, snap);
        if (regexResult instanceof TemplateMatch.Matched) {
            return regexResult;
        }
        if (!(regexResult instanceof TemplateMatch.Unmatched)) {
            return regexResult;
        }

        NlpTokenizer                       tokenizer         = tokenizerFor(namespaceName);
        List<AnnotatedToken>               inputTokens       = tokenizer.tokenize(input);
        io.casehub.platform.api.nlp.TextNormaliser normaliser = namespaceNormalisers.getOrDefault(namespaceName, new io.casehub.template.registry.nlp.svo.LemmaTextNormaliser(tokenizer));
        io.casehub.platform.api.nlp.NormalisedText normalised = normaliser.normalise(input);
        TemplateMatch.Matched              bestMatch         = null;
        String                             nearMissTemplate  = null;
        String                             nearMissPattern   = null;
        double                             nearMissScore     = 0.0;
        float[]                            inputEmbedding    = null;
        ConcurrentMap<String, Set<String>> namespaceSynonyms = synonyms.get(namespaceName);

        for (var templateEntry : ns.templates().entrySet()) {
            TemplateDefinition                      def      = templateEntry.getValue();
            String                                  key      = namespaceName + ":" + def.name();
            NlpTemplateCompiler.CompiledNlpTemplate compiled = nlpCompiled.get(key);
            if (compiled == null) {continue;}

            for (int i = 0; i < compiled.matchers().size(); i++) {
                Set<String> keywords = compiled.keywordSets().get(i);
                boolean passesPreFilter = computePassesPreFilter(
                        input, key, i, keywords, normalised, namespaceSynonyms);

                if (!passesPreFilter) {
                    if (denseEmbedder != null) {
                        try {
                            if (inputEmbedding == null) {
                                inputEmbedding = computeInputEmbedding(inputTokens);
                            }
                            String  embKey      = namespaceName + ":" + def.name() + ":" + i;
                            float[] templateEmb = templateEmbeddings.get(embKey);
                            if (templateEmb != null && inputEmbedding != null) {
                                double similarity = cosineSimilarity(templateEmb, inputEmbedding);
                                if (similarity >= embeddingSimilarityThreshold) {
                                    StructuralMatcher matcher = compiled.matchers().get(i);
                                    var               result  = matcher.match(inputTokens, def.variables());
                                    if (result.isPresent() && result.get().score() > localScoreThreshold) {
                                        learnSynonyms(namespaceName, keywords, inputTokens);
                                        if (bestMatch == null || result.get().score() > bestMatch.score()) {
                                            bestMatch = new TemplateMatch.Matched(
                                                    namespaceName, def.name(), i,
                                                    result.get().fields(), result.get().score(),
                                                    ns.version());
                                        }
                                    } else if (result.isPresent() && result.get().score() > nearMissScore) {
                                        nearMissScore    = result.get().score();
                                        nearMissTemplate = def.name();
                                        nearMissPattern  = def.patterns().get(i);
                                    }
                                }
                            }
                        } catch (Exception e) {
                            LOG.log(Level.WARNING, "Embedding rescue failed for namespace " + namespaceName, e);
                        }
                    }
                    continue;
                }

                StructuralMatcher matcher = compiled.matchers().get(i);
                var               result  = matcher.match(inputTokens, def.variables());
                if (result.isPresent() && result.get().score() > localScoreThreshold) {
                    if (bestMatch == null || result.get().score() > bestMatch.score()) {
                        bestMatch = new TemplateMatch.Matched(
                                namespaceName, def.name(), i,
                                result.get().fields(), result.get().score(),
                                ns.version());
                    }
                } else if (result.isPresent() && result.get().score() > nearMissScore) {
                    nearMissScore    = result.get().score();
                    nearMissTemplate = def.name();
                    nearMissPattern  = def.patterns().get(i);
                }
            }
        }

        if (bestMatch != null) {
            return bestMatch;
        }
        if (nearMissTemplate != null) {
            return new TemplateMatch.NearMiss(
                    namespaceName, input, nearMissTemplate,
                    TemplateFormatHelper.formatSuggestion(nearMissPattern));
        }
        return new TemplateMatch.Unmatched(input);
    }

    @Override
    public TemplateMatch match(String input) {
        TemplateMatch.Matched  bestMatch    = null;
        TemplateMatch.NearMiss bestNearMiss = null;

        for (String ns : namespaces()) {
            TemplateMatch result = match(ns, input);
            if (result instanceof TemplateMatch.Matched matched) {
                if (matched.score() == 1.0) {
                    return matched;
                }
                if (bestMatch == null || matched.score() > bestMatch.score()) {
                    bestMatch = matched;
                }
            } else if (result instanceof TemplateMatch.NearMiss nearMiss) {
                if (bestNearMiss == null) {
                    bestNearMiss = nearMiss;
                }
            }
        }

        if (bestMatch != null) {
            return bestMatch;
        }
        if (bestNearMiss != null) {
            return bestNearMiss;
        }
        return new TemplateMatch.Unmatched(input);
    }

    @Override
    public TemplateMatch match(String namespaceName, String input) {
        TemplateMatch result = super.match(namespaceName, input);
        if (result instanceof TemplateMatch.Matched) {
            return result;
        }
        return adaptiveFallback(namespaceName, input);
    }

    @Override
    public TemplateMatch matchStructural(String input) {
        TemplateMatch.Matched bestMatch = null;
        for (String ns : namespaces()) {
            TemplateMatch result = super.match(ns, input);
            if (result instanceof TemplateMatch.Matched matched) {
                if (matched.score() == 1.0) {return matched;}
                if (bestMatch == null || matched.score() > bestMatch.score()) {
                    bestMatch = matched;
                }
            }
        }
        return bestMatch != null ? bestMatch : new TemplateMatch.Unmatched(input);
    }

    @Override
    public TemplateMatch matchStructural(String namespaceName, String input) {
        return super.match(namespaceName, input);
    }


    @Override
    public MatchTraceResult matchWithTrace(String namespaceName, String input) {
        MatchTraceResult structuralResult = super.matchWithTrace(namespaceName, input);
        if (structuralResult.result() instanceof TemplateMatch.Matched) {
            return structuralResult;
        }

        TemplateMatch adaptiveResult = adaptiveFallback(namespaceName, input);
        List<CandidateTrace> candidates = new ArrayList<>(
                structuralResult.trace().candidates());

        if (adaptiveResult instanceof TemplateMatch.Matched matched) {
            candidates.add(new CandidateTrace(
                    namespaceName, matched.templateName(), -1, -1.0, -1.0, CandidateOutcome.ADAPTIVE_MATCHED, List.of(), matched.score()));
            return new MatchTraceResult(adaptiveResult,
                                        new MatchTrace(candidates,
                                                       namespaceName + ":" + matched.templateName(),
                                                       matched.score()));
        }

        return new MatchTraceResult(adaptiveResult,
                                    new MatchTrace(candidates, null, 0.0));
    }


    @Override
    protected List<CandidateTrace> matchInNamespaceWithTrace(
            String namespaceName, TemplateNamespace ns,
            String input, Snapshot snap) {
        List<CandidateTrace> candidates = new java.util.ArrayList<>(
                super.matchInNamespaceWithTrace(namespaceName, ns, input, snap));

        if (denseEmbedder == null && nliClassifier == null) {return candidates;}

        NlpTokenizer                       tokenizer         = tokenizerFor(namespaceName);
        List<AnnotatedToken>               inputTokens       = tokenizer.tokenize(input);
        io.casehub.platform.api.nlp.TextNormaliser traceNormaliser = namespaceNormalisers.getOrDefault(namespaceName, new io.casehub.template.registry.nlp.svo.LemmaTextNormaliser(tokenizer));
        io.casehub.platform.api.nlp.NormalisedText traceNormalised = traceNormaliser.normalise(input);
        float[]                            inputEmbedding    = null;
        ConcurrentMap<String, Set<String>> namespaceSynonyms = synonyms.get(namespaceName);

        for (var templateEntry : ns.templates().entrySet()) {
            TemplateDefinition                      def      = templateEntry.getValue();
            String                                  key      = namespaceName + ":" + def.name();
            NlpTemplateCompiler.CompiledNlpTemplate compiled = nlpCompiled.get(key);
            if (compiled == null) {continue;}

            for (int i = 0; i < compiled.matchers().size(); i++) {
                Set<String> keywords = compiled.keywordSets().get(i);
                boolean passesPreFilter = computePassesPreFilter(
                        input, key, i, keywords, traceNormalised, namespaceSynonyms);
                double affinity = passesPreFilter ? 1.0 : 0.0;

                if (!passesPreFilter) {
                    boolean rescued = false;
                    if (denseEmbedder != null) {
                        try {
                            if (inputEmbedding == null) {
                                inputEmbedding = computeInputEmbedding(inputTokens);
                            }
                            String  embKey      = namespaceName + ":" + def.name() + ":" + i;
                            float[] templateEmb = templateEmbeddings.get(embKey);
                            if (templateEmb != null && inputEmbedding != null) {
                                double similarity = cosineSimilarity(templateEmb, inputEmbedding);
                                if (similarity >= embeddingSimilarityThreshold) {
                                    StructuralMatcher  matcher     = compiled.matchers().get(i);
                                    var                traceResult = matcher.matchWithTrace(inputTokens, def.variables());
                                    List<ElementTrace> elements    = traceResult.elements();
                                    rescued = true;
                                    if (traceResult.result().isPresent()
                                        && traceResult.result().get().score() > localScoreThreshold) {
                                        double score = traceResult.result().get().score();
                                        candidates.add(new CandidateTrace(
                                                namespaceName, def.name(), i, affinity, similarity,
                                                CandidateOutcome.EMBEDDING_RESCUED, elements, score));
                                    } else {
                                        candidates.add(new CandidateTrace(
                                                namespaceName, def.name(), i, affinity, similarity,
                                                CandidateOutcome.STRUCTURAL_FAILED, List.of(), 0.0));
                                    }
                                } else {
                                    rescued = true;
                                    candidates.add(new CandidateTrace(
                                            namespaceName, def.name(), i, affinity, similarity,
                                            CandidateOutcome.EMBEDDING_FILTERED, List.of(), 0.0));
                                }
                            }
                        } catch (Exception e) {
                            LOG.log(Level.WARNING, "Embedding trace failed for namespace " + namespaceName, e);
                        }
                    }
                    if (!rescued) {
                        CandidateOutcome filterOutcome = nliClassifier != null
                                ? CandidateOutcome.NLI_FILTERED
                                : CandidateOutcome.KEYWORD_FILTERED;
                        candidates.add(new CandidateTrace(
                                namespaceName, def.name(), i, affinity, -1.0,
                                filterOutcome, List.of(), 0.0));
                    }
                }
            }
        }
        return candidates;
    }

    private void computeTemplateEmbeddings(TemplateNamespace namespace) {
        if (denseEmbedder == null) {return;}
        for (var templateEntry : namespace.templates().entrySet()) {
            TemplateDefinition                      def      = templateEntry.getValue();
            String                                  key      = namespace.name() + ":" + def.name();
            NlpTemplateCompiler.CompiledNlpTemplate compiled = nlpCompiled.get(key);
            if (compiled == null) {continue;}

            for (int i = 0; i < compiled.keywordSets().size(); i++) {
                Set<String> keywords = compiled.keywordSets().get(i);
                if (keywords.isEmpty()) {continue;}
                try {
                    String  phrase = String.join(" ", keywords);
                    float[] vec    = denseEmbedder.embed(phrase);
                    templateEmbeddings.put(key + ":" + i, vec);
                } catch (Exception e) {
                    LOG.log(Level.WARNING, "Failed to embed template " + key + " pattern " + i, e);
                }
            }
        }
    }

    private float[] computeInputEmbedding(List<AnnotatedToken> inputTokens) {
        Set<String> inputLemmas = new LinkedHashSet<>();
        for (AnnotatedToken token : inputTokens) {
            String lemma = token.lemma().toLowerCase();
            if (!lemma.isBlank()) {
                inputLemmas.add(lemma);
            }
        }
        if (inputLemmas.isEmpty()) {return null;}
        String phrase = String.join(" ", inputLemmas);
        return denseEmbedder.embed(phrase);
    }

    private static double cosineSimilarity(float[] a, float[] b) {
        double dot = 0.0, normA = 0.0, normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        return denom == 0.0 ? 0.0 : dot / denom;
    }


    ConcurrentMap<String, ConcurrentMap<String, Set<String>>> synonyms() {
        return synonyms;
    }


    private void learnSynonyms(String namespaceName, Set<String> templateKeywords,
                               List<AnnotatedToken> inputTokens) {
        if (denseEmbedder == null) {return;}

        Set<String> inputLemmas = new LinkedHashSet<>();
        for (AnnotatedToken t : inputTokens) {
            String lemma = t.lemma().toLowerCase();
            if (!lemma.isBlank()) {inputLemmas.add(lemma);}
        }

        List<String> missing = new java.util.ArrayList<>();
        for (String kw : templateKeywords) {
            if (!inputLemmas.contains(kw)) {missing.add(kw);}
        }
        if (missing.isEmpty()) {return;}

        List<String> inputLemmaList = new java.util.ArrayList<>(inputLemmas);
        try {
            List<float[]> missingEmbeddings = denseEmbedder.embedBatch(missing);
            List<float[]> inputEmbeddings = denseEmbedder.embedBatch(inputLemmaList);

            var namespaceSynonyms = synonyms.computeIfAbsent(namespaceName,
                                                             k -> new ConcurrentHashMap<>());

            for (int m = 0; m < missing.size(); m++) {
                float[] mVec      = missingEmbeddings.get(m);
                double  bestSim   = 0.0;
                String  bestLemma = null;
                for (int j = 0; j < inputLemmaList.size(); j++) {
                    double sim = cosineSimilarity(mVec, inputEmbeddings.get(j));
                    if (sim > bestSim) {
                        bestSim   = sim;
                        bestLemma = inputLemmaList.get(j);
                    }
                }
                if (bestSim >= SYNONYM_LEARNING_THRESHOLD && bestLemma != null) {
                    String keyword = missing.get(m);
                    String synonym = bestLemma;
                    namespaceSynonyms.computeIfAbsent(keyword,
                                                      k -> ConcurrentHashMap.newKeySet()).add(synonym);
                    if (corpusRegistry != null) {
                        asyncStore(() -> corpusRegistry.resolve(namespaceName + ":synonyms")
                            .ifPresent(corpus -> corpus.register(keyword, Set.of(synonym))));
                    }
                }
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Synonym learning failed for namespace " + namespaceName, e);
        }
    }

    private TemplateMatch adaptiveFallback(String namespaceName, String input) {
        var                       cacheKey = new ClassificationCache.CacheKey(namespaceName, input);
        ClassificationCache.Entry cached   = classificationCache.get(cacheKey);
        if (cached != null) {
            TemplateMatch cachedMatch = cached.toTemplateMatch(namespaceName);
            return cachedMatch != null ? cachedMatch
                                       : new TemplateMatch.Unmatched(input);
        }

        TemplateNamespace ns = getNamespaceFromSnapshot(namespaceName);
        if (ns == null) {
            return new TemplateMatch.Unmatched(input);
        }

        List<TemplateCandidate> candidates = ns.templates().values()
                                               .stream().map(TemplateCandidate::from).toList();

        ClassificationResult cr;
        try {
            cr = fallbackMatcher.classify(input, candidates, ns.language());
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Adaptive fallback failed for input in namespace "
                                   + namespaceName, e);
            return new TemplateMatch.Unmatched(input);
        }

        if (cr instanceof ClassificationResult.Matched matched) {
            if (!ns.templates().containsKey(matched.templateName())) {
                LOG.log(Level.WARNING, "LLM returned unknown template name ''{0}'' in namespace {1}",
                        new Object[]{matched.templateName(), namespaceName});
                classificationCache.putNegative(cacheKey);
                return new TemplateMatch.Unmatched(input);
            }

            TemplateDefinition def = ns.templates().get(matched.templateName());
            if (def != null) {
                for (var entry : def.variables().entrySet()) {
                    String                                           fieldValue = matched.fields().get(entry.getKey());
                    VariableConstraint constraint = entry.getValue();
                    if (constraint instanceof VariableConstraint.EnumConstraint ec) {
                        if (fieldValue == null || ec.values().stream().noneMatch(v -> v.equalsIgnoreCase(fieldValue))) {
                            classificationCache.putNegative(cacheKey);
                            return new TemplateMatch.Unmatched(input);
                        }
                    } else if (constraint instanceof VariableConstraint.StringConstraint sc) {
                        if (sc.required() && (fieldValue == null || fieldValue.isBlank())) {
                            classificationCache.putNegative(cacheKey);
                            return new TemplateMatch.Unmatched(input);
                        }
                    }
                }
            }

            classificationCache.putPositive(cacheKey, matched);

            ConfidenceScore llmConfidence = ConfidenceScore.of(
                    matched.confidence(), autoThreshold, confirmThreshold);
            if (llmConfidence.band() != ConfidenceBand.ESCALATE) {
                tryRegisterVariation(namespaceName, matched);
            }

            return new TemplateMatch.Matched(
                    namespaceName, matched.templateName(), -1,
                    matched.fields(), matched.confidence(), ns.version());
        }

        classificationCache.putNegative(cacheKey);
        return new TemplateMatch.Unmatched(input);
    }

    private void tryRegisterVariation(String namespaceName,
                                      ClassificationResult.Matched matched) {
        String variation = matched.suggestedVariation();

        TemplateNamespace ns = getNamespaceFromSnapshot(namespaceName);
        if (ns == null) {return;}
        if (ns.config() != null && ns.config().governance()) {return;}
        TemplateDefinition def = ns.templates().get(matched.templateName());
        if (def == null) {return;}

        if (!preservesAllVariables(variation, def.variables())) {
            return;
        }

        List<CollisionDetector.Collision> collisions =
                CollisionDetector.detect(
                        List.of(variation), def.variables(),
                        namespaceName, matched.templateName(), this);

        if (collisions.isEmpty()) {
            registerLearnedVariation(namespaceName, matched.templateName(), variation);
            if (corpusRegistry != null) {
                asyncStore(() -> corpusRegistry.resolve(namespaceName).ifPresent(corpus ->
                    corpus.register(matched.templateName(), Set.of(variation))));
            }
        } else {
            LOG.log(Level.WARNING, "Variation ''{0}'' collides with {1}:{2} — not registered",
                    new Object[]{variation, collisions.get(0).collidingNamespace(),
                                 collisions.get(0).collidingTemplate()});
        }
    }

    private boolean preservesAllVariables(
            String variation, Map<String, VariableConstraint> variables) {
        for (String varName : variables.keySet()) {
            if (!variation.contains("${" + varName + "}")) {
                return false;
            }
        }
        return true;
    }

    private void registerLearnedVariation(
            String namespaceName, String templateName, String variation) {
        TemplateNamespace ns = getNamespaceFromSnapshot(namespaceName);
        if (ns == null) {return;}
        TemplateDefinition def = ns.templates().get(templateName);
        if (def == null || def.patterns().contains(variation)) {return;}

        List<String> expanded = new ArrayList<>(def.patterns());
        expanded.add(variation);
        TemplateDefinition expandedDef =
                new TemplateDefinition(def.name(), expanded, def.variables(), def.messageFormat());
        Map<String, TemplateDefinition> expandedTemplates =
                new LinkedHashMap<>(ns.templates());
        expandedTemplates.put(def.name(), expandedDef);
        TemplateNamespace expandedNs = new TemplateNamespace(
                ns.name(), expandedTemplates, ns.language(), ns.version(), ns.config());

        replaceOrRegister(expandedNs);
    }

    void registerLearnedVariationAndPersist(String namespaceName, String templateName, String variation) {
        registerLearnedVariation(namespaceName, templateName, variation);
        if (corpusRegistry != null) {
            asyncStore(() -> corpusRegistry.resolve(namespaceName).ifPresent(corpus ->
                corpus.register(templateName, Set.of(variation))));
        }
    }

    @Override
    public java.util.Optional<NamespaceMatchConfig> namespaceConfig(String namespaceName) {
        TemplateNamespace ns = getNamespaceFromSnapshot(namespaceName);
        return ns != null ? java.util.Optional.ofNullable(ns.config()) : java.util.Optional.empty();
    }

    public void registerPromotedTemplate(String namespaceName, TemplateDefinition template) {
        TemplateNamespace ns = getNamespaceFromSnapshot(namespaceName);
        if (ns != null) {
            Map<String, TemplateDefinition> expanded = new LinkedHashMap<>(ns.templates());
            expanded.put(template.name(), template);
            TemplateNamespace expandedNs = new TemplateNamespace(
                    ns.name(), expanded, ns.language(), ns.version(), ns.config());
            replaceOrRegister(expandedNs);
        } else {
            register(new TemplateNamespace(namespaceName, Map.of(template.name(), template)));
        }
    }

}
