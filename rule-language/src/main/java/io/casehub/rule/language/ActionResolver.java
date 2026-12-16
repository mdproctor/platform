package io.casehub.rule.language;

import io.casehub.rule.language.api.tree.ActionResolution;

@FunctionalInterface
public interface ActionResolver {
    ActionResolution resolve(String actionText, CheckScope scope);
}
