package io.casehub.rule.language.api;

import java.util.List;

public record MatchDiagnostic(List<TierDiagnostic> tiers) {
    public MatchDiagnostic {
        tiers = tiers == null ? List.of() : List.copyOf(tiers);
    }

    public sealed interface TierDiagnostic {
        record StrictDiagnostic(String nearestShape, List<String> nearestExamples) implements TierDiagnostic {
            public StrictDiagnostic {
                nearestExamples = nearestExamples == null ? List.of() : List.copyOf(nearestExamples);
            }
        }

        record SchemaDiagnostic(String closestStage, String stoppedBy, List<String> candidates,
                                boolean candidateCapped, String cappedAtStage) implements TierDiagnostic {
            public SchemaDiagnostic {
                candidates = candidates == null ? List.of() : List.copyOf(candidates);
            }
        }

        record FlexibleDiagnostic(List<String> unknownWords, String failedStep) implements TierDiagnostic {
            public FlexibleDiagnostic {
                unknownWords = unknownWords == null ? List.of() : List.copyOf(unknownWords);
            }
        }
    }
}
