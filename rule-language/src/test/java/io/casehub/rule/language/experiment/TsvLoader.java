package io.casehub.rule.language.experiment;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class TsvLoader {

    public record TestCase(String id, String model, String text, String kind) {}

    private TsvLoader() {}

    public static List<TestCase> load(String resourcePath) {
        List<TestCase> cases = new ArrayList<>();
        var is = TsvLoader.class.getResourceAsStream(resourcePath);
        if (is == null) return cases;
        try (var reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                String[] parts = line.split("\t", 4);
                if (parts.length >= 4) {
                    cases.add(new TestCase(parts[0], parts[1], parts[2], parts[3]));
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return cases;
    }
}
