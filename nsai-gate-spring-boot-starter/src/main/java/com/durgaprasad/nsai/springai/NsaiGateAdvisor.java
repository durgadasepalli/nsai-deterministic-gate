package com.durgaprasad.nsai.springai;

import com.durgaprasad.nsai.gate.GateEnforcer;
import com.durgaprasad.nsai.gate.exception.ComplianceViolationException;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.core.Ordered;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Spring AI advisor that puts the deterministic gate around a {@code ChatClient} call.
 * <p>
 * It makes the same decision as {@code @NSDeterministicGate} (both use {@link GateEnforcer}): the
 * model's answer is returned unchanged when every rule passes, repaired in {@code SOFT_REPAIR} mode
 * when the rule source can repair it, and otherwise the call throws
 * {@link ComplianceViolationException}. It fails closed: no intent, an empty answer, an unknown rule
 * source or a streaming call never lets an unchecked answer through.
 *
 * <pre>{@code
 * String offer = chatClient.prompt()
 *         .user("Draft a loan offer for ...")
 *         .advisors(nsaiGateAdvisor)
 *         .advisors(a -> a.param(NsaiGateAdvisor.INTENT, "LOAN_OFFER"))
 *         .call()
 *         .content();
 * }</pre>
 *
 * The advisor runs first ({@link Ordered#HIGHEST_PRECEDENCE}), so it sees the final answer after
 * every other advisor has run. Streaming is not supported: a streamed answer reaches the caller
 * before it can be checked as a whole, so {@code .stream()} fails; use {@code .call()}.
 */
public class NsaiGateAdvisor implements CallAdvisor, StreamAdvisor {

    /** Advisor parameter that names the intent whose rules apply to this call. */
    public static final String INTENT = "nsai.gate.intent";

    /** Value passed to the rule source as {@code origin}. */
    static final String ORIGIN = "SPRING-AI-ADVISOR";

    private final GateEnforcer enforcer;
    private final String defaultIntent;
    private final String source;
    private final boolean allowRepair;
    private final int order;

    /**
     * @param enforcer      the gate decision
     * @param defaultIntent intent used when a call sets no {@link #INTENT} parameter; may be {@code null}
     * @param source        the rule source, e.g. {@code LOCAL_RULES} or {@code NEO4J_RULES}
     * @param allowRepair   whether {@code SOFT_REPAIR} may repair the answer
     */
    public NsaiGateAdvisor(GateEnforcer enforcer, String defaultIntent, String source, boolean allowRepair) {
        this(enforcer, defaultIntent, source, allowRepair, Ordered.HIGHEST_PRECEDENCE);
    }

    public NsaiGateAdvisor(GateEnforcer enforcer, String defaultIntent, String source, boolean allowRepair,
                           int order) {
        this.enforcer = Objects.requireNonNull(enforcer, "enforcer");
        this.defaultIntent = defaultIntent;
        this.source = Objects.requireNonNull(source, "source");
        this.allowRepair = allowRepair;
        this.order = order;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        // Resolve the intent before calling the model: a call without one fails without spending tokens.
        String intent = resolveIntent(request);

        ChatClientResponse response = chain.nextCall(request);

        ChatResponse chatResponse = response.chatResponse();
        if (chatResponse == null || chatResponse.getResults() == null || chatResponse.getResults().isEmpty()) {
            throw emptyAnswer(intent);
        }

        boolean changed = false;
        List<Generation> checked = new ArrayList<>();
        for (Generation generation : chatResponse.getResults()) {
            AssistantMessage output = generation.getOutput();
            String text = output == null ? null : output.getText();
            if (text == null || text.isBlank()) {
                throw emptyAnswer(intent);
            }
            String result = enforcer.enforce(intent, source, text, allowRepair, ORIGIN);
            if (result.equals(text)) {
                checked.add(generation);
            } else {
                changed = true;
                checked.add(withText(generation, result));
            }
        }

        if (!changed) {
            return response;
        }
        return response.mutate()
                .chatResponse(new ChatResponse(checked, chatResponse.getMetadata()))
                .build();
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        String intent = resolveIntentOrNull(request);
        return Flux.error(new ComplianceViolationException(
                "NsaiGateAdvisor does not support streaming (intent " + intent + "): a streamed answer reaches "
                        + "the caller before it can be checked as a whole. Use .call() instead of .stream()."));
    }

    @Override
    public String getName() {
        return "NsaiGateAdvisor";
    }

    @Override
    public int getOrder() {
        return order;
    }

    private String resolveIntent(ChatClientRequest request) {
        String intent = resolveIntentOrNull(request);
        if (intent == null) {
            throw new IllegalStateException("NsaiGateAdvisor: no intent for this call. Set it per call with "
                    + ".advisors(a -> a.param(NsaiGateAdvisor.INTENT, \"YOUR_INTENT\")) or set "
                    + "nsai.gateway.spring-ai.default-intent.");
        }
        return intent;
    }

    private String resolveIntentOrNull(ChatClientRequest request) {
        Object fromCall = request.context() == null ? null : request.context().get(INTENT);
        if (fromCall != null && !fromCall.toString().isBlank()) {
            return fromCall.toString();
        }
        return defaultIntent == null || defaultIntent.isBlank() ? null : defaultIntent;
    }

    private static ComplianceViolationException emptyAnswer(String intent) {
        return new ComplianceViolationException(
                "Execution halted: the model returned no text to check for intent: " + intent, intent, List.of());
    }

    /** Copy of the generation with new text; metadata, tool calls and media are kept. */
    private static Generation withText(Generation generation, String text) {
        AssistantMessage original = generation.getOutput();
        AssistantMessage repaired = AssistantMessage.builder()
                .content(text)
                .properties(original.getMetadata())
                .toolCalls(original.getToolCalls())
                .media(original.getMedia())
                .build();
        return new Generation(repaired, generation.getMetadata());
    }
}
