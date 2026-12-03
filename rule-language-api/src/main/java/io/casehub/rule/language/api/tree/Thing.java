package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeId;

public sealed interface Thing {

    record Bound(BindingId binding) implements Thing {}

    record Nav(Thing from, RelationId relation) implements Thing {}

    record Select(Thing owner, RelationId relation, Filter filter, Order order) implements Thing {}

    record Named(String name, TypeId type) implements Thing {
        public Named {
            java.util.Objects.requireNonNull(name, "name");
            java.util.Objects.requireNonNull(type, "type");
        }
    }

}
