package io.casehub.rule.language.verification;

import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.tree.*;

import java.util.*;

public final class NoInventedThingsCheck {

    private NoInventedThingsCheck() {}

    public static List<VerificationFailure> check(Clause tree,
                                                   List<Clause> itemContext,
                                                   ModelDescriptor model,
                                                   TypeId rootType) {
        Set<String> boundTypes = new LinkedHashSet<>();
        boundTypes.add(rootType.name());

        if (itemContext != null) {
            for (Clause ctx : itemContext) {
                collectBoundTypes(ctx, model, rootType, boundTypes);
            }
        }

        List<VerificationFailure> failures = new ArrayList<>();
        checkThingsInClause(tree, model, boundTypes, failures);
        return failures;
    }

    private static void collectBoundTypes(Clause clause, ModelDescriptor model,
                                           TypeId rootType, Set<String> boundTypes) {
        switch (clause) {
            case Clause.Exists e -> {
                collectThingBoundTypes(e.owner(), model, rootType, boundTypes);
                var rel = findRelation(e.relation(), model);
                if (rel != null) boundTypes.add(rel.targetType());
            }
            case Clause.Compare c -> {
                collectValueBoundTypes(c.left(), model, rootType, boundTypes);
                collectValueBoundTypes(c.right(), model, rootType, boundTypes);
            }
            case Clause.Not n -> collectBoundTypes(n.clause(), model, rootType, boundTypes);
            default -> {}
        }
    }

    private static void collectThingBoundTypes(Thing thing, ModelDescriptor model,
                                                TypeId rootType, Set<String> boundTypes) {
        switch (thing) {
            case Thing.Nav nav -> {
                collectThingBoundTypes(nav.from(), model, rootType, boundTypes);
                var rel = findRelation(nav.relation(), model);
                if (rel != null) boundTypes.add(rel.targetType());
            }
            case Thing.Bound b -> boundTypes.add(rootType.name());
            default -> {}
        }
    }

    private static void collectValueBoundTypes(Value value, ModelDescriptor model,
                                                TypeId rootType, Set<String> boundTypes) {
        if (value instanceof Value.Prop p) {
            collectThingBoundTypes(p.thing(), model, rootType, boundTypes);
        }
    }

    private static void checkThingsInClause(Clause clause, ModelDescriptor model,
                                             Set<String> boundTypes,
                                             List<VerificationFailure> failures) {
        switch (clause) {
            case Clause.Compare c -> {
                checkThingsInValue(c.left(), model, boundTypes, failures);
                checkThingsInValue(c.right(), model, boundTypes, failures);
            }
            case Clause.Exists e -> checkThing(e.owner(), model, boundTypes, failures);
            case Clause.State s -> checkThing(s.thing(), model, boundTypes, failures);
            case Clause.Not n -> checkThingsInClause(n.clause(), model, boundTypes, failures);
            case Clause.SameThing st -> {
                checkThing(st.a(), model, boundTypes, failures);
                checkThing(st.b(), model, boundTypes, failures);
            }
            default -> {}
        }
    }

    private static void checkThingsInValue(Value value, ModelDescriptor model,
                                            Set<String> boundTypes,
                                            List<VerificationFailure> failures) {
        if (value instanceof Value.Prop p) {
            checkThing(p.thing(), model, boundTypes, failures);
        }
    }

    private static void checkThing(Thing thing, ModelDescriptor model,
                                    Set<String> boundTypes,
                                    List<VerificationFailure> failures) {
        switch (thing) {
            case Thing.Nav nav -> {
                checkThing(nav.from(), model, boundTypes, failures);
                var rel = findRelation(nav.relation(), model);
                if (rel != null) {
                    int reachable = countReachableRelations(rel.targetType(), model, boundTypes);
                    if (reachable == 0) {
                        failures.add(new VerificationFailure("no-invented-things",
                                "Definite reference to '" + rel.targetType() +
                                        "' has no antecedent in the item"));
                    }
                }
            }
            case Thing.Bound b -> {}
            case Thing.Select s -> checkThing(s.owner(), model, boundTypes, failures);
            case Thing.Named n -> {}
        }
    }

    private static int countReachableRelations(String targetType, ModelDescriptor model,
                                                Set<String> boundTypes) {
        int count = 0;
        if (boundTypes.contains(targetType)) return 1;
        for (String bt : boundTypes) {
            for (RelationDescriptor rel : model.relationsOf(bt)) {
                if (rel.targetType().equals(targetType)) count++;
            }
        }
        return count;
    }

    private static RelationDescriptor findRelation(RelationId relId, ModelDescriptor model) {
        for (var type : model.allTypes()) {
            for (var rel : model.relationsOf(type.name())) {
                if (rel.memberId().owner().equals(relId.owner())
                        && rel.memberId().name().equals(relId.name())) {
                    return rel;
                }
            }
        }
        return null;
    }
}
