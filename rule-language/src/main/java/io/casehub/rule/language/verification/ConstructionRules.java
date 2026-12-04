package io.casehub.rule.language.verification;

import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.tree.*;

import java.util.ArrayList;
import java.util.List;

public final class ConstructionRules {

    private ConstructionRules() {}

    public static List<VerificationFailure> check(Clause tree, ModelDescriptor model) {
        List<VerificationFailure> failures = new ArrayList<>();
        checkClause(tree, model, failures);
        return failures;
    }

    private static void checkClause(Clause clause, ModelDescriptor model, List<VerificationFailure> failures) {
        switch (clause) {
            case Clause.Compare c -> checkCompare(c, failures);
            case Clause.SameThing st -> checkSameThing(st, failures);
            case Clause.Not n -> checkClause(n.clause(), model, failures);
            case Clause.Exists e -> {}
            case Clause.State s -> {}
            case Clause.Between b -> {}
            case Clause.DateRelation d -> {}
            case Clause.Change ch -> {}
            case Clause.NameType nt -> {}
        }
    }

    private static void checkCompare(Clause.Compare c, List<VerificationFailure> failures) {
        if (c.left().equals(c.right())) {
            failures.add(new VerificationFailure("construction",
                    "Self-comparison: left and right sides are identical"));
        }
    }

    private static void checkSameThing(Clause.SameThing st, List<VerificationFailure> failures) {
        if (st.a().equals(st.b())) {
            failures.add(new VerificationFailure("construction",
                    "SameThing with identical things is always trivially true"));
        }
    }
}
