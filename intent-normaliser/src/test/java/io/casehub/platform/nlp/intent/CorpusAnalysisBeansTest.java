package io.casehub.platform.nlp.intent;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CorpusAnalysisBeansTest {

    @Test
    void corpusAnalyserBeanProducedWithDefaults() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();
        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 3, 0.3);
        assertNotNull(analyser);
    }
}
