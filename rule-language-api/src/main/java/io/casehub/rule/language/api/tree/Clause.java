package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.EnumValueId;
import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeId;

import java.time.Duration;

public sealed interface Clause {

    record Compare(Value left, Op op, Value right) implements Clause {}

    record Between(Value value, Value low, Value high) implements Clause {}

    record State(Thing thing, MemberId property, EnumValueId value, boolean negated) implements Clause {}

    record Exists(Thing owner, RelationId relation, Filter filter,
                  Window window, Quantity quantity) implements Clause {}

    record SameThing(Thing a, Thing b, boolean negated) implements Clause {}

    record DateRelation(Value date, DateOp op, Duration duration, Value other) implements Clause {}

    record Change(Thing thing, MemberId property, ChangeKind kind, Value limit) implements Clause {}

    record Not(Clause clause) implements Clause {}

    record NameType(String name, TypeId type) implements Clause {
        public NameType {
            java.util.Objects.requireNonNull(name, "name");
            java.util.Objects.requireNonNull(type, "type");
        }
    }

}
