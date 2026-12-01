package io.casehub.yaml.step.catalog;

import java.util.Map;

public record AnnotationContext(
    String documentType,
    Map<String, Object> documentMetadata
) {}
