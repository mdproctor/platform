package io.casehub.rule.language.api;

import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.BindingId;
import io.casehub.rule.language.api.tree.Op;
import io.casehub.rule.language.api.tree.Value;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MatchResultTest {

    private final Clause sampleTree = new Clause.Compare(
            new Value.Prop(new Thing.Bound(new BindingId(0)),
                    new MemberId(new TypeId("billing", "Invoice"), "total")),
            Op.GT,
            new Value.Literal(10000, "$10,000", null));

    @Test
    void acceptedExhaustiveSwitch() {
        MatchResult result = new MatchResult.Accepted(
                sampleTree, "the invoice total is over $10,000",
                StatementKind.CONDITION, MatchResult.TierSource.STRICT, null);
        String label = switch (result) {
            case MatchResult.Accepted a -> "accepted:" + a.source();
            case MatchResult.Rejected r -> "rejected";
            case MatchResult.Ambiguous a -> "ambiguous";
            case MatchResult.Unmatched u -> "unmatched";
        };
        assertEquals("accepted:STRICT", label);
    }

    @Test
    void acceptedDefaultsConditionKind() {
        var a = new MatchResult.Accepted(sampleTree, "text",
                null, MatchResult.TierSource.STRICT, null);
        assertEquals(StatementKind.CONDITION, a.kind());
    }

    @Test
    void acceptedDefaultsPassedVerification() {
        var a = new MatchResult.Accepted(sampleTree, "text",
                StatementKind.CONDITION, MatchResult.TierSource.STRICT, null);
        assertTrue(a.verifications().passed());
    }

    @Test
    void verificationResultPassedFactory() {
        var v = MatchResult.VerificationResult.allPassed();
        assertTrue(v.passed());
        assertTrue(v.failures().isEmpty());
    }

    @Test
    void verificationResultFailedFactory() {
        var failures = List.of(
                new MatchResult.VerificationFailure("conservation", "dropped negation"));
        var v = MatchResult.VerificationResult.failed(failures);
        assertFalse(v.passed());
        assertEquals(1, v.failures().size());
    }

    @Test
    void unmatchedRequiresDiagnostic() {
        assertThrows(NullPointerException.class, () -> new MatchResult.Unmatched(null));
    }

    @Test
    void tierSourceValues() {
        assertEquals(4, MatchResult.TierSource.values().length);
    }
}
