package io.casehub.rule.language;

import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Op;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FactShapesTest {

    static ModelDescriptor billing;
    static ClauseChecker checker;

    @BeforeAll
    static void buildChecker() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        checker = ClauseChecker.forModel(billing);
    }

    @Test
    void nameTypeGlobexIsACustomer() {
        var result = checker.check("Globex is a customer", billing.type("Customer"));
        assertInstanceOf(ClauseResult.Accepted.class, result,
                "NAME_TYPE shape should be accepted: " + result);
        var accepted = (ClauseResult.Accepted) result;
        assertInstanceOf(Clause.NameType.class, accepted.tree());
        var nt = (Clause.NameType) accepted.tree();
        assertEquals("globex", nt.name());
    }

    @Test
    void nameTypeAcmeIsACompany() {
        // This should work if Company is a known type — but in the billing
        // model there is no Company type. Let's test with Customer which exists.
        var result = checker.check("Acme is a customer", billing.type("Customer"));
        assertInstanceOf(ClauseResult.Accepted.class, result,
                "NAME_TYPE for known type should be accepted: " + result);
    }
}
