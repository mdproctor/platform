package io.casehub.rule.language.api;

import java.util.List;
import java.util.Objects;

public record PropertyDescriptor(
        MemberId memberId,
        List<String> words,
        ValueKind valueKind,
        String elementType,
        String currency,
        boolean nullable,
        String javaName,
        String javaType,
        List<EnumValueDescriptor> enumValues,
        boolean singleValued
) {
    public PropertyDescriptor {
        Objects.requireNonNull(memberId, "memberId");
        words = words == null ? List.of() : List.copyOf(words);
        Objects.requireNonNull(valueKind, "valueKind");
        enumValues = enumValues == null ? List.of() : List.copyOf(enumValues);
        if (!singleValued && valueKind == ValueKind.ENUM) {singleValued = true;}
    }

    public PropertyDescriptor(MemberId memberId, List<String> words, ValueKind valueKind,
                              String elementType, String currency, boolean nullable,
                              String javaName, String javaType, List<EnumValueDescriptor> enumValues) {
        this(memberId, words, valueKind, elementType, currency, nullable, javaName, javaType, enumValues, false);
    }
}
