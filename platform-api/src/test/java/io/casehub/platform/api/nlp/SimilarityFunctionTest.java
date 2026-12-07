package io.casehub.platform.api.nlp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SimilarityFunctionTest {

    @Test
    void identicalStringsScoreOne() {
        SimilarityFunction exact = (a, b) -> a.equals(b) ? 1.0 : 0.0;
        assertEquals(1.0, exact.score("hello", "hello"));
    }

    @Test
    void differentStringsScoreZero() {
        SimilarityFunction exact = (a, b) -> a.equals(b) ? 1.0 : 0.0;
        assertEquals(0.0, exact.score("hello", "world"));
    }

    @Test
    void lambdaImplementation() {
        SimilarityFunction length = (a, b) -> {
            int max = Math.max(a.length(), b.length());
            if (max == 0) return 1.0;
            return 1.0 - (double) Math.abs(a.length() - b.length()) / max;
        };
        assertEquals(1.0, length.score("abc", "xyz"));
        assertTrue(length.score("ab", "abcd") < 1.0);
        assertTrue(length.score("ab", "abcd") > 0.0);
    }
}
