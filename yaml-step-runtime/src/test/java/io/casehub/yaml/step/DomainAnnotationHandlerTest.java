package io.casehub.yaml.step;

import io.casehub.yaml.core.annotation.Annotation;
import io.casehub.yaml.core.annotation.AnnotationExtractor;
import io.casehub.yaml.core.annotation.AnnotationMap;
import io.casehub.yaml.plugin.api.Definition;
import io.casehub.yaml.plugin.api.Portability;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.step.catalog.AnnotationContext;
import io.casehub.yaml.step.catalog.DomainAnnotationHandler;
import io.casehub.yaml.step.catalog.ResolvedStep;
import io.casehub.yaml.step.catalog.Walker;
import io.casehub.yaml.step.catalog.CompositePluginRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DomainAnnotationHandlerTest {

    private static Definition defn(String name) {
        return new Definition(name, null, Map.of(), Map.of(), Portability.JAVA,
                (params, services) -> Result.of(Map.of()), null);
    }

    private final CompositePluginRegistry registry = new CompositePluginRegistry() {{
        register(defn("rest-request"));
        register(defn("echo"));
    }};

    static class TestAnnotationHandler implements DomainAnnotationHandler {
        final String annotationName;
        final List<Annotation> receivedAnnotations = new ArrayList<>();

        TestAnnotationHandler(String annotationName) {
            this.annotationName = annotationName;
        }

        @Override
        public Set<String> handledAnnotations() {
            return Set.of(annotationName);
        }

        @Override
        public void process(ResolvedStep step, List<Annotation> annotations, AnnotationContext ctx) {
            receivedAnnotations.addAll(annotations);
        }
    }

    @Test
    void walkerCallsDomainAnnotationHandler() {
        var handler = new TestAnnotationHandler("audit");
        String yaml = """
                #@audit(step-1)
                - echo:
                    message: hello
                """;
        AnnotationMap annotations = AnnotationExtractor.extractSection(yaml);
        List<Map<String, Object>> steps = List.of(Map.of("echo", Map.of("message", "hello")));
        var resolved = Walker.resolve(steps, registry, annotations, List.of(handler));
        assertEquals(1, handler.receivedAnnotations.size());
        assertEquals("audit", handler.receivedAnnotations.getFirst().name());
        assertEquals("step-1", handler.receivedAnnotations.getFirst().stringArg(0));
    }

    @Test
    void migratedDecoratorsStillWork() {
        var handler = new TestAnnotationHandler("audit");
        String yaml = """
                #@timeout(5s)
                #@audit(step-1)
                - echo:
                    message: hello
                """;
        AnnotationMap annotations = AnnotationExtractor.extractSection(yaml);
        List<Map<String, Object>> steps = List.of(Map.of("echo", Map.of("message", "hello")));
        var resolved = Walker.resolve(steps, registry, annotations, List.of(handler));
        assertEquals("5s", resolved.getFirst().decorators().get("timeout"));
        assertEquals(1, handler.receivedAnnotations.size());
        assertEquals("audit", handler.receivedAnnotations.getFirst().name());
    }

    @Test
    void noHandlersMeansNoError() {
        String yaml = """
                #@timeout(5s)
                - echo:
                    message: hello
                """;
        AnnotationMap annotations = AnnotationExtractor.extractSection(yaml);
        List<Map<String, Object>> steps = List.of(Map.of("echo", Map.of("message", "hello")));
        var resolved = Walker.resolve(steps, registry, annotations, List.of());
        assertEquals("5s", resolved.getFirst().decorators().get("timeout"));
    }

    @Test
    void existingOverloadsStillWork() {
        String yaml = """
                name: Test
                steps:
                  #@timeout(5s)
                  - echo:
                      message: hello
                """;
        AnnotationMap annotations = AnnotationExtractor.extract(yaml);
        List<Map<String, Object>> steps = List.of(Map.of("echo", Map.of("message", "hello")));
        var resolved = Walker.resolve(steps, registry, annotations);
        assertEquals("5s", resolved.getFirst().decorators().get("timeout"));
    }
}
