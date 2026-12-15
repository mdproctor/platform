package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.VariationCorpus;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VariationSeedingObserverTest {

    static class StubCorpus implements VariationCorpus {
        final Map<String, Set<String>> data = new HashMap<>();

        @Override
        public Optional<String> lookup(String s) {
            return data.entrySet().stream()
                       .filter(e -> e.getValue().contains(s) || e.getKey().equals(s))
                       .map(Map.Entry::getKey).findFirst();
        }

        @Override
        public void register(String canonical, Set<String> variations) {
            data.computeIfAbsent(canonical, k -> new HashSet<>()).addAll(variations);
        }

        @Override
        public Set<String> variationsOf(String canonical) {
            return data.getOrDefault(canonical, Set.of());
        }

        @Override
        public int size() {return data.size();}
    }

    static class StubSeeder implements IntentVariationSeeder {
        int callCount = 0;

        @Override
        public Set<String> seed(AtomicIntent intent) {
            callCount++;
            return Set.of("please " + intent.name(), "can you " + intent.name());
        }
    }

    private static VariationSeedingObserver observerWith(StubCorpus corpus, StubSeeder seeder) {
        return new VariationSeedingObserver(corpus, () -> java.util.Optional.of(seeder));
    }

    private static VariationSeedingObserver observerNoSeeder(StubCorpus corpus) {
        return new VariationSeedingObserver(corpus, java.util.Optional::empty);
    }

    private static VariationSeedingObserver observerNoCorpus(StubSeeder seeder) {
        return new VariationSeedingObserver(null, () -> java.util.Optional.of(seeder));
    }


    @Test
    void seeder_called_on_registration_and_variations_stored() {
        var corpus   = new StubCorpus();
        var seeder   = new StubSeeder();
        var observer = observerWith(corpus, seeder);

        observer.onIntentRegistered(new IntentRegisteredEvent(
                new AtomicIntent("book-flight", "travel", Set.of("destination"))));

        assertFalse(corpus.variationsOf("book-flight").isEmpty());
        assertTrue(corpus.variationsOf("book-flight").contains("please book-flight"));
        assertEquals(1, seeder.callCount);
    }

    @Test
    void no_seeder_is_a_noop() {
        var corpus   = new StubCorpus();
        var observer = observerNoSeeder(corpus);

        observer.onIntentRegistered(new IntentRegisteredEvent(
                new AtomicIntent("check-status", "ops", Set.of())));

        assertTrue(corpus.variationsOf("check-status").isEmpty());
    }

    @Test
    void idempotent_re_registration_does_not_call_seeder_twice() {
        var corpus   = new StubCorpus();
        var seeder   = new StubSeeder();
        var observer = observerWith(corpus, seeder);

        var event = new IntentRegisteredEvent(new AtomicIntent("find-account", "banking", Set.of()));
        observer.onIntentRegistered(event);
        observer.onIntentRegistered(event); // second event — idempotent

        assertEquals(1, seeder.callCount, "Seeder must be called only once (idempotent)");
    }

    @Test
    void no_corpus_is_a_noop() {
        var seeder   = new StubSeeder();
        var observer = observerNoCorpus(seeder);

        observer.onIntentRegistered(new IntentRegisteredEvent(
                new AtomicIntent("send-email", "comms", Set.of())));

        assertEquals(0, seeder.callCount, "Seeder must not be called when no corpus is available");
    }

}
