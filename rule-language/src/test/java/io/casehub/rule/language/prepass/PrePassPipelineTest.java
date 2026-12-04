package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.prepass.PrePassPipeline.PrePassResult;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PrePassPipelineTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
    }

    @Test
    void emptyPipelineReturnsInputAsOnlyCandidate() {
        var pipeline = new PrePassPipeline(List.of());
        PrePassResult result = pipeline.run("the invoice total is over $10,000", lexicon, billing);
        assertEquals(1, result.candidates().size());
        assertEquals("the invoice total is over $10,000", result.candidates().get(0));
        assertFalse(result.capped());
        assertNull(result.cappedAtStage());
    }

    @Test
    void stageRewriteProducesCandidates() {
        PrePassStage doubler = new PrePassStage() {
            @Override public String name() { return "doubler"; }
            @Override public List<String> rewrite(String input, Lexicon l, ModelDescriptor m) {
                return List.of(input, input + " (copy)");
            }
        };
        var pipeline = new PrePassPipeline(List.of(doubler));
        PrePassResult result = pipeline.run("hello", lexicon, billing);
        assertEquals(2, result.candidates().size());
        assertFalse(result.capped());
    }

    @Test
    void emptyRewritePassesThroughOriginal() {
        PrePassStage noOp = new PrePassStage() {
            @Override public String name() { return "noop"; }
            @Override public List<String> rewrite(String input, Lexicon l, ModelDescriptor m) {
                return List.of();
            }
        };
        var pipeline = new PrePassPipeline(List.of(noOp));
        PrePassResult result = pipeline.run("original", lexicon, billing);
        assertEquals(1, result.candidates().size());
        assertEquals("original", result.candidates().get(0));
    }

    @Test
    void cappingTriggersAtMaxCandidates() {
        PrePassStage exploder = new PrePassStage() {
            @Override public String name() { return "exploder"; }
            @Override public List<String> rewrite(String input, Lexicon l, ModelDescriptor m) {
                var result = new java.util.ArrayList<String>();
                for (int i = 0; i < 100; i++) result.add(input + "-" + i);
                return result;
            }
        };
        var pipeline = new PrePassPipeline(List.of(exploder));
        PrePassResult result = pipeline.run("boom", lexicon, billing);
        assertTrue(result.capped());
        assertEquals("exploder", result.cappedAtStage());
    }

    @Test
    void stagesComposeSequentially() {
        PrePassStage prefix = new PrePassStage() {
            @Override public String name() { return "prefix"; }
            @Override public List<String> rewrite(String input, Lexicon l, ModelDescriptor m) {
                return List.of("pre:" + input);
            }
        };
        PrePassStage suffix = new PrePassStage() {
            @Override public String name() { return "suffix"; }
            @Override public List<String> rewrite(String input, Lexicon l, ModelDescriptor m) {
                return List.of(input + ":post");
            }
        };
        var pipeline = new PrePassPipeline(List.of(prefix, suffix));
        PrePassResult result = pipeline.run("x", lexicon, billing);
        assertEquals(1, result.candidates().size());
        assertEquals("pre:x:post", result.candidates().get(0));
    }

    @Test
    void defaultStagesOrderedBySafety() {
        var pipeline = PrePassPipeline.defaultPipeline();
        PrePassResult result = pipeline.run("the invoice total is over $10,000", lexicon, billing);
        assertFalse(result.capped());
        assertFalse(result.candidates().isEmpty());
    }
}
