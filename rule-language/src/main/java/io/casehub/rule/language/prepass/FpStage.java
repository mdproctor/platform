package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class FpStage implements PrePassStage {

    private static final Pattern COMMA_NUMBER = Pattern.compile("(\\d{1,3}(?:,\\d{3})+)");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s{2,}");

    @Override
    public String name() { return "FP"; }

    @Override
    public List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model) {
        String result = input;

        // Normalise comma-separated numbers: "1,000" → "1000"
        Matcher m = COMMA_NUMBER.matcher(result);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, m.group(0).replace(",", ""));
        }
        m.appendTail(sb);
        result = sb.toString();

        // Collapse multiple spaces
        result = MULTI_SPACE.matcher(result).replaceAll(" ").trim();

        if (result.equals(input)) return List.of();
        return List.of(result);
    }
}
