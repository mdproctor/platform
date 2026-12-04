package io.casehub.rule.language.verification;

import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.PropertyDescriptor;
import io.casehub.rule.language.api.tree.*;

import java.util.*;

public final class ConsistencyCheck {

    private ConsistencyCheck() {}

    public static List<VerificationFailure> check(List<Clause> trees, ModelDescriptor model) {
        List<VerificationFailure> failures = new ArrayList<>();

        Map<String, Set<String>> stateAssertions = new LinkedHashMap<>();

        for (Clause tree : trees) {
            collectStateAssertions(tree, model, stateAssertions);
        }

        for (var entry : stateAssertions.entrySet()) {
            if (entry.getValue().size() > 1) {
                failures.add(new VerificationFailure("consistency",
                        "Contradictory values for single-valued property '" +
                                entry.getKey() + "': " + entry.getValue()));
            }
        }

        return failures;
    }

    private static void collectStateAssertions(Clause clause, ModelDescriptor model,
                                                Map<String, Set<String>> assertions) {
        switch (clause) {
            case Clause.State s -> {
                if (!s.negated()) {
                    String propKey = thingKey(s.thing()) + "." + s.property().name();
                    var prop = findProperty(s.property(), model);
                    if (prop != null && prop.singleValued()) {
                        assertions.computeIfAbsent(propKey, k -> new LinkedHashSet<>())
                                .add(s.value().constant());
                    }
                }
            }
            case Clause.Not n -> collectStateAssertions(n.clause(), model, assertions);
            default -> {}
        }
    }

    private static String thingKey(Thing thing) {
        return switch (thing) {
            case Thing.Bound b -> "bound:" + b.binding().ordinal();
            case Thing.Nav n -> thingKey(n.from()) + "." + n.relation().name();
            case Thing.Select s -> thingKey(s.owner()) + "[" + s.relation().name() + "]";
            case Thing.Named n -> "named:" + n.name();
        };
    }

    private static PropertyDescriptor findProperty(io.casehub.rule.language.api.MemberId memberId,
                                                     ModelDescriptor model) {
        for (var type : model.allTypes()) {
            for (var prop : model.propertiesOf(type.name())) {
                if (prop.memberId().equals(memberId)) {
                    return prop;
                }
            }
        }
        return null;
    }
}
