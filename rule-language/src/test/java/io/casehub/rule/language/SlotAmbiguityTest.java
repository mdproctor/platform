package io.casehub.rule.language;

import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.testmodel.Household;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SlotAmbiguityTest {

    static ModelDescriptor household;
    static ClauseChecker checker;

    @BeforeAll
    static void buildModel() {
        household = new ReflectionModelProvider().build("household", Household.class);
        checker = ClauseChecker.forModel(household);
    }

    @Test
    void twoRelationsToSameTypeProducesAmbiguousResult() {
        // "the person age is over 18" from Household root.
        // "person" matches both the members relation (→Person) and the
        // neighbors relation (→Person). The slot resolves to two different
        // Thing.Nav paths, producing two distinct trees. The checker should
        // report Ambiguous, not silently pick the first.
        var result = checker.check(
                "the person age is over 18",
                household.type("Household"));

        assertInstanceOf(ClauseResult.Ambiguous.class, result,
                "Two relations to the same type should produce distinct navigations → Ambiguous, " +
                        "not Accepted from first-parse-only");
        var ambiguous = (ClauseResult.Ambiguous) result;
        assertEquals(2, ambiguous.readings().size(),
                "Should have exactly 2 readings — one per relation");
    }
}
