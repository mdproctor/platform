package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.RelationDescriptor;
import io.casehub.rule.language.api.TypeDescriptor;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RefStage implements PrePassStage {

    @Override
    public String name() { return "REF"; }

    @Override
    public List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model) {
        // Rewrite possessive patterns: "the customer's invoice total" →
        // "the invoice total of the customer"
        for (TypeDescriptor type : model.allTypes()) {
            String typeWord = type.word();
            Pattern possessive = Pattern.compile(
                    "(?i)\\bthe\\s+" + Pattern.quote(typeWord) + "'s\\s+(\\S+(?:\\s+\\S+)?)",
                    Pattern.CASE_INSENSITIVE);
            Matcher m = possessive.matcher(input);
            if (m.find()) {
                String property = m.group(1);
                // Check if the property word belongs to a related type
                for (RelationDescriptor rel : model.relationsOf(type.name())) {
                    TypeDescriptor relType = model.type(rel.targetType());
                    if (relType != null) {
                        for (var prop : model.propertiesOf(rel.targetType())) {
                            String propPhrase = String.join(" ", prop.words());
                            if (property.toLowerCase().startsWith(propPhrase.toLowerCase())) {
                                String rewritten = input.substring(0, m.start())
                                        + "the " + propPhrase + " of the " + typeWord
                                        + input.substring(m.start() + m.group(0).length());
                                return List.of(rewritten.trim());
                            }
                        }
                    }
                }
            }
        }
        return List.of();
    }
}
