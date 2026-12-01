package io.casehub.yaml.step.catalog;

import io.casehub.yaml.core.annotation.Annotation;

import java.util.List;
import java.util.Set;

public interface DomainAnnotationHandler {
    Set<String> handledAnnotations();
    void process(ResolvedStep step, List<Annotation> annotations, AnnotationContext ctx);
}
