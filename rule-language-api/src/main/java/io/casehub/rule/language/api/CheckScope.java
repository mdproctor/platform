package io.casehub.rule.language.api;

import io.casehub.rule.language.api.tree.BindingId;

import java.util.List;

public record CheckScope(List<ScopeEntry> bindings) {
    public record ScopeEntry(
            BindingId id,
            TypeId type,
            String label,
            boolean implicit
    ) {}

    public static CheckScope singleSubject(TypeId type) {
        return new CheckScope(List.of(
                new ScopeEntry(new BindingId(0), type, null, true)));
    }
}
