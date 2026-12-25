package io.casehub.platform.agent.gate;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class GatedChatModel implements ChatModel {

    private final ChatModel delegate;
    private final List<AdmissionStrategy> strategies;
    private final Duration acquireTimeout;
    private final boolean active;

    public GatedChatModel(ChatModel delegate, AgentGateProperties properties) {
        this.delegate = delegate;
        this.acquireTimeout = properties.acquireTimeout();

        var built = new ArrayList<AdmissionStrategy>();
        var sw = properties.slidingWindow();
        if (sw.maxActions() > 0) {
            built.add(new SlidingWindowStrategy(sw.maxActions(),
                    Duration.ofSeconds(sw.windowSeconds())));
        }
        var tb = properties.tokenBucket();
        if (tb.permitsPerSecond() > 0) {
            int burst = tb.burstCapacity() > 0 ? tb.burstCapacity()
                    : (int) Math.ceil(tb.permitsPerSecond());
            built.add(new TokenBucketStrategy(tb.permitsPerSecond(), burst));
        }
        var cc = properties.concurrency();
        if (cc.max() > 0) {
            built.add(new ConcurrencyStrategy(cc.max()));
        }

        this.strategies = List.copyOf(built);
        this.active = !built.isEmpty();
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        if (!active) {
            return delegate.chat(request);
        }
        AdmissionUtils.acquireAll(strategies, acquireTimeout);
        try {
            return delegate.chat(request);
        } finally {
            AdmissionUtils.releaseAll(strategies);
        }
    }
}
