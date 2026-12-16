package io.casehub.rule.language;

import io.casehub.rule.language.api.CheckScope;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.*;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ActionRegistry {

    private final List<ActionForm> forms = new ArrayList<>();

    public void register(ActionForm form) {
        forms.add(form);
    }

    public Action resolve(String actionText, CheckScope scope) {
        for (var form : forms) {
            var match = tryMatch(actionText, form, scope);
            if (match != null) return match;
        }
        return null;
    }

    private Action tryMatch(String actionText, ActionForm form, CheckScope scope) {
        String pattern = form.pattern();
        var placeholderTypes = new ArrayList<String>();
        String regex = buildRegex(pattern, placeholderTypes);

        Matcher matcher = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(actionText);
        if (!matcher.matches()) return null;

        var args = new LinkedHashMap<String, ActionArg>();
        for (int i = 0; i < placeholderTypes.size(); i++) {
            String typeName = placeholderTypes.get(i);

            for (var entry : form.parameters().entrySet()) {
                if (entry.getValue().name().equals(typeName)) {
                    var binding = findBinding(entry.getValue(), scope);
                    if (binding != null) {
                        args.put(entry.getKey(), new ActionArg.ThingRef(new Thing.Bound(binding)));
                    }
                    break;
                }
            }
        }

        return new Action(form.id(), args);
    }

    private static String buildRegex(String pattern, List<String> placeholderTypes) {
        var sb = new StringBuilder();
        int i = 0;
        while (i < pattern.length()) {
            if (pattern.charAt(i) == '<') {
                int end = pattern.indexOf('>', i);
                if (end > i) {
                    placeholderTypes.add(pattern.substring(i + 1, end));
                    sb.append("(.+?)");
                    i = end + 1;
                    continue;
                }
            }
            char c = pattern.charAt(i);
            if ("\\[]{}()*+?.^$|".indexOf(c) >= 0) sb.append('\\');
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    private static BindingId findBinding(TypeId expectedType, CheckScope scope) {
        for (var entry : scope.bindings()) {
            if (entry.type().equals(expectedType)) return entry.id();
        }
        return scope.bindings().isEmpty() ? new BindingId(0) : scope.bindings().get(0).id();
    }
}
