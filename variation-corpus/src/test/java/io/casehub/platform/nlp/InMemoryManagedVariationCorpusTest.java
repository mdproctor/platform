package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryManagedVariationCorpusTest {

    private InMemoryManagedVariationCorpus corpus;

    @BeforeEach
    void setUp() {
        corpus = new InMemoryManagedVariationCorpus();
    }

    @Test
    void implementsManagedVariationCorpus() {
        assertThat(corpus).isInstanceOf(ManagedVariationCorpus.class);
    }

    @Test
    void registerAndLookup() {
        corpus.register("hello", Set.of("hi", "hey"));
        assertThat(corpus.lookup("hi")).contains("hello");
        assertThat(corpus.lookup("hey")).contains("hello");
        assertThat(corpus.lookup("hello")).contains("hello");
    }

    @Test
    void lookupUnknownReturnsEmpty() {
        assertThat(corpus.lookup("unknown")).isEmpty();
    }

    @Test
    void variationsOf() {
        corpus.register("hello", Set.of("hi", "hey"));
        assertThat(corpus.variationsOf("hello")).containsExactlyInAnyOrder("hi", "hey");
    }

    @Test
    void variationsOfUnknownReturnsEmpty() {
        assertThat(corpus.variationsOf("unknown")).isEmpty();
    }

    @Test
    void size() {
        corpus.register("hello", Set.of("hi"));
        corpus.register("goodbye", Set.of("bye"));
        assertThat(corpus.size()).isEqualTo(2);
    }

    @Test
    void registerMergesVariations() {
        corpus.register("hello", Set.of("hi"));
        corpus.register("hello", Set.of("hey"));
        assertThat(corpus.variationsOf("hello")).containsExactlyInAnyOrder("hi", "hey");
    }

    @Test
    void removeSurfaceForm() {
        corpus.register("hello", Set.of("hi", "hey"));
        assertThat(corpus.remove("hello", "hi")).isTrue();
        assertThat(corpus.lookup("hi")).isEmpty();
        assertThat(corpus.lookup("hey")).contains("hello");
    }

    @Test
    void removeNonexistentReturnsFalse() {
        assertThat(corpus.remove("hello", "hi")).isFalse();
    }

    @Test
    void removeCanonical() {
        corpus.register("hello", Set.of("hi", "hey"));
        assertThat(corpus.removeCanonical("hello")).isTrue();
        assertThat(corpus.lookup("hi")).isEmpty();
        assertThat(corpus.lookup("hello")).isEmpty();
        assertThat(corpus.size()).isEqualTo(0);
    }

    @Test
    void allCanonicals() {
        corpus.register("hello", Set.of("hi"));
        corpus.register("goodbye", Set.of("bye"));
        assertThat(corpus.allCanonicals()).containsExactlyInAnyOrder("hello", "goodbye");
    }

    @Test
    void searchFindsCanonicals() {
        corpus.register("hello world", Set.of("hi"));
        assertThat(corpus.search("hello")).contains("hello world");
    }

    @Test
    void searchFindsSurfaceForms() {
        corpus.register("hello", Set.of("good morning"));
        assertThat(corpus.search("morning")).contains("good morning");
    }

    @Test
    void searchIsCaseInsensitive() {
        corpus.register("Hello", Set.of("HI"));
        assertThat(corpus.search("hello")).contains("Hello");
        assertThat(corpus.search("hi")).contains("HI");
    }

    @Test
    void lastUpdatedNullInitially() {
        assertThat(corpus.lastUpdated()).isNull();
    }

    @Test
    void lastUpdatedAfterRegister() {
        corpus.register("hello", Set.of("hi"));
        assertThat(corpus.lastUpdated()).isNotNull();
    }

    @Test
    void lastUpdatedAfterRemove() {
        corpus.register("hello", Set.of("hi"));
        var afterRegister = corpus.lastUpdated();
        corpus.remove("hello", "hi");
        assertThat(corpus.lastUpdated()).isAfterOrEqualTo(afterRegister);
    }

    @Test
    void lookupIncrementsHitCountAndLastHitAt() {
        var clock   = java.time.Clock.fixed(java.time.Instant.parse("2026-01-15T10:00:00Z"), java.time.ZoneOffset.UTC);
        var tracked = new InMemoryManagedVariationCorpus(clock);
        tracked.register("run", Set.of("running", "jog"));

        tracked.lookup("running");
        tracked.lookup("running");
        tracked.lookup("jog");

        var stats = tracked.hitStats("run");
        assertThat(stats).hasSize(3); // "run" (canonical) + "running" + "jog"

        var runningStat = stats.stream().filter(s -> s.surfaceForm().equals("running")).findFirst().orElseThrow();
        assertThat(runningStat.hitCount()).isEqualTo(2);
        assertThat(runningStat.lastHitAt()).isEqualTo(java.time.Instant.parse("2026-01-15T10:00:00Z"));
        assertThat(runningStat.canonical()).isEqualTo("run");

        var jogStat = stats.stream().filter(s -> s.surfaceForm().equals("jog")).findFirst().orElseThrow();
        assertThat(jogStat.hitCount()).isEqualTo(1);
    }

    @Test
    void lookupMissDoesNotRecordHit() {
        var tracked = new InMemoryManagedVariationCorpus(java.time.Clock.systemUTC());
        tracked.register("run", Set.of("running"));

        tracked.lookup("unknown");

        var stats       = tracked.hitStats("run");
        var runningStat = stats.stream().filter(s -> s.surfaceForm().equals("running")).findFirst().orElseThrow();
        assertThat(runningStat.hitCount()).isEqualTo(0);
        assertThat(runningStat.lastHitAt()).isNull();
    }

    @Test
    void registerSetsRegisteredAt() {
        var clock   = java.time.Clock.fixed(java.time.Instant.parse("2026-06-01T00:00:00Z"), java.time.ZoneOffset.UTC);
        var tracked = new InMemoryManagedVariationCorpus(clock);
        tracked.register("run", Set.of("running"));

        var stats       = tracked.hitStats("run");
        var runningStat = stats.stream().filter(s -> s.surfaceForm().equals("running")).findFirst().orElseThrow();
        assertThat(runningStat.registeredAt()).isEqualTo(java.time.Instant.parse("2026-06-01T00:00:00Z"));
    }

    @Test
    void removeVariationRemovesItsStats() {
        var tracked = new InMemoryManagedVariationCorpus(java.time.Clock.systemUTC());
        tracked.register("run", Set.of("running", "jog"));
        tracked.lookup("running");

        tracked.remove("run", "running");

        var stats = tracked.hitStats("run");
        assertThat(stats.stream().map(s -> s.surfaceForm()).toList())
                .containsExactlyInAnyOrder("run", "jog");
    }

    @Test
    void removeCanonicalRemovesAllStats() {
        var tracked = new InMemoryManagedVariationCorpus(java.time.Clock.systemUTC());
        tracked.register("run", Set.of("running", "jog"));

        tracked.removeCanonical("run");

        assertThat(tracked.hitStats("run")).isEmpty();
    }

    @Test
    void totalHitsIsMaintainedAcrossLookups() {
        var tracked = new InMemoryManagedVariationCorpus(java.time.Clock.systemUTC());
        tracked.register("run", Set.of("running"));
        tracked.register("walk", Set.of("walking"));

        tracked.lookup("running");
        tracked.lookup("running");
        tracked.lookup("walking");
        tracked.lookup("unknown"); // miss — should not count

        assertThat(tracked.totalHits()).isEqualTo(3);
    }

    @Test
    void lookupCanonicalItselfRecordsHit() {
        var tracked = new InMemoryManagedVariationCorpus(java.time.Clock.systemUTC());
        tracked.register("run", Set.of("running"));

        tracked.lookup("run"); // canonical maps to itself

        var stats         = tracked.hitStats("run");
        var canonicalStat = stats.stream().filter(s -> s.surfaceForm().equals("run")).findFirst();
        assertThat(canonicalStat).isPresent();
        assertThat(canonicalStat.get().hitCount()).isEqualTo(1);
    }

    @Test
    void mergePreservesExistingRegisteredAt() {
        var clock   = java.time.Clock.fixed(java.time.Instant.parse("2026-01-01T00:00:00Z"), java.time.ZoneOffset.UTC);
        var tracked = new InMemoryManagedVariationCorpus(clock);
        tracked.register("run", Set.of("running"));

        // Re-register with new variations — existing registeredAt should be preserved
        tracked.register("run", Set.of("jogging"));

        var stats       = tracked.hitStats("run");
        var runningStat = stats.stream().filter(s -> s.surfaceForm().equals("running")).findFirst().orElseThrow();
        assertThat(runningStat.registeredAt()).isEqualTo(java.time.Instant.parse("2026-01-01T00:00:00Z"));
    }

    @Test
    void registerWithSourceStoresSource() {
        var tracked = new InMemoryManagedVariationCorpus(java.time.Clock.systemUTC());
        tracked.register("run", Set.of("running"), "CONFIRMED");

        var stats       = tracked.hitStats("run");
        var runningStat = stats.stream().filter(s -> s.surfaceForm().equals("running")).findFirst().orElseThrow();
        assertThat(runningStat.source()).isEqualTo("CONFIRMED");
    }

    @Test
    void registerWithoutSourceDefaultsToUnknown() {
        var tracked = new InMemoryManagedVariationCorpus(java.time.Clock.systemUTC());
        tracked.register("run", Set.of("running"));

        var stats       = tracked.hitStats("run");
        var runningStat = stats.stream().filter(s -> s.surfaceForm().equals("running")).findFirst().orElseThrow();
        assertThat(runningStat.source()).isEqualTo("UNKNOWN");
    }

    @Test
    void registerTemplateAndRetrieve() {
        corpus.registerTemplate("book-flight", "please {action} a {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        assertThat(corpus.allTemplates("book-flight")).containsExactly("please {action} a {destination}");
    }

    @Test
    void allTemplatesReturnsEmptyForUnknownCanonical() {
        assertThat(corpus.allTemplates("unknown")).isEmpty();
    }

    @Test
    void registerTemplateMergesMultiplePatterns() {
        corpus.registerTemplate("book-flight", "please {action} a {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        corpus.registerTemplate("book-flight", "can you {action} to {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        assertThat(corpus.allTemplates("book-flight")).containsExactlyInAnyOrder(
                "please {action} a {destination}", "can you {action} to {destination}");
    }

    @Test
    void registerTemplateDuplicatePatternIsIdempotent() {
        corpus.registerTemplate("book-flight", "please {action} a {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        corpus.registerTemplate("book-flight", "please {action} a {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        assertThat(corpus.allTemplates("book-flight")).hasSize(1);
    }

    @Test
    void removeTemplate() {
        corpus.registerTemplate("book-flight", "please {action} a {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        corpus.registerTemplate("book-flight", "can you {action} to {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        assertThat(corpus.removeTemplate("book-flight", "please {action} a {destination}")).isTrue();
        assertThat(corpus.allTemplates("book-flight")).containsExactly("can you {action} to {destination}");
    }

    @Test
    void removeTemplateReturnsFalseForUnknown() {
        assertThat(corpus.removeTemplate("book-flight", "nonexistent")).isFalse();
    }

    @Test
    void templateDetailsOfReturnsFieldTypes() {
        corpus.registerTemplate("book-flight", "please {action} a {destination}",
                                java.util.Map.of("action", "VERB", "destination", "LOCATION"));
        var details = corpus.templateDetailsOf("book-flight");
        assertThat(details).hasSize(1);
        assertThat(details.get(0).canonical()).isEqualTo("book-flight");
        assertThat(details.get(0).pattern()).isEqualTo("please {action} a {destination}");
        assertThat(details.get(0).fieldTypes()).containsEntry("action", "VERB")
                                               .containsEntry("destination", "LOCATION");
    }


}
