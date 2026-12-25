package io.casehub.platform.agent.gate;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GatedChatModelTest {

    private static final ChatResponse OK_RESPONSE = ChatResponse.builder()
            .aiMessage(AiMessage.from("ok")).build();

    @Test
    void delegatesWhenNoStrategiesConfigured() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(OK_RESPONSE);

        var gated = new GatedChatModel(delegate, emptyProperties());

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();
        ChatResponse response = gated.chat(request);

        assertEquals("ok", response.aiMessage().text());
        verify(delegate).chat(request);
    }

    @Test
    void acquiresAndReleasesOnSuccess() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(OK_RESPONSE);

        var gated = new GatedChatModel(delegate, concurrencyProperties(5));

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();
        ChatResponse response = gated.chat(request);

        assertEquals("ok", response.aiMessage().text());
        verify(delegate).chat(request);
    }

    @Test
    void releasesOnException() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenThrow(new RuntimeException("boom"));

        var gated = new GatedChatModel(delegate, concurrencyProperties(5));

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();
        assertThrows(RuntimeException.class, () -> gated.chat(request));
    }

    @Test
    void concurrencyLimitRejectsWhenFull() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenAnswer(inv -> {
            Thread.sleep(500);
            return OK_RESPONSE;
        });

        var gated = new GatedChatModel(delegate, concurrencyProperties(1));
        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();

        Thread t = new Thread(() -> gated.chat(request));
        t.start();
        try { Thread.sleep(50); } catch (InterruptedException ignored) {}

        assertThrows(RuntimeException.class, () -> gated.chat(request));
        try { t.join(2000); } catch (InterruptedException ignored) {}
    }

    private static AgentGateProperties emptyProperties() {
        return new AgentGateProperties() {
            public Duration acquireTimeout() { return Duration.ofSeconds(5); }
            public Duration queryAcquireTimeout() { return Duration.ofSeconds(5); }
            public Concurrency concurrency() { return () -> 0; }
            public TokenBucketConfig tokenBucket() { return new TokenBucketConfig() {
                public double permitsPerSecond() { return 0; }
                public int burstCapacity() { return 0; }
            }; }
            public SlidingWindow slidingWindow() { return new SlidingWindow() {
                public int maxActions() { return 0; }
                public int windowSeconds() { return 60; }
            }; }
            public Reaper reaper() { return new Reaper() {
                public Duration scanInterval() { return Duration.ofMinutes(1); }
                public Duration warnThreshold() { return Duration.ofMinutes(5); }
                public boolean forceCloseEnabled() { return false; }
                public Duration forceCloseThreshold() { return Duration.ofMinutes(10); }
                public Duration maxRegistryAge() { return Duration.ofHours(1); }
            }; }
        };
    }

    private static AgentGateProperties concurrencyProperties(int max) {
        var empty = emptyProperties();
        return new AgentGateProperties() {
            public Duration acquireTimeout() { return Duration.ofMillis(100); }
            public Duration queryAcquireTimeout() { return Duration.ofMillis(100); }
            public Concurrency concurrency() { return () -> max; }
            public TokenBucketConfig tokenBucket() { return empty.tokenBucket(); }
            public SlidingWindow slidingWindow() { return empty.slidingWindow(); }
            public Reaper reaper() { return empty.reaper(); }
        };
    }
}
