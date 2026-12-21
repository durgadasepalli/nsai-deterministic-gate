package com.durgaprasad.nsai.springai;

import com.durgaprasad.nsai.core.SymbolicConnector;
import com.durgaprasad.nsai.gate.GateEnforcer;
import com.durgaprasad.nsai.gate.config.EnforcementConfig;
import com.durgaprasad.nsai.gate.config.EnforcementMode;
import com.durgaprasad.nsai.gate.exception.ComplianceViolationException;
import com.durgaprasad.nsai.local.LocalRuleConnector;
import com.durgaprasad.nsai.local.rules.RuleEvaluator;
import com.durgaprasad.nsai.local.rules.RuleSetLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.Ordered;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NsaiGateAdvisorTest {

    private static NsaiGateAdvisor advisor(EnforcementMode mode, String defaultIntent) throws Exception {
        return new NsaiGateAdvisor(new GateEnforcer(List.of(localRules()), config(mode)),
                defaultIntent, LocalRuleConnector.SOURCE_ID, true);
    }

    private static LocalRuleConnector localRules() throws Exception {
        try (InputStream in = NsaiGateAdvisorTest.class.getResourceAsStream("/rules/minimal-rules.yaml")) {
            return new LocalRuleConnector(new RuleEvaluator(RuleSetLoader.load(in, "minimal-rules.yaml")));
        }
    }

    private static EnforcementConfig config(EnforcementMode mode) {
        EnforcementConfig config = new EnforcementConfig();
        config.setMode(mode);
        return config;
    }

    private static ChatClientRequest request(String intent) {
        return new ChatClientRequest(new Prompt("Draft a loan offer"),
                intent == null ? Map.of() : Map.of(NsaiGateAdvisor.INTENT, intent));
    }

    private static CallAdvisorChain answering(String text) {
        AssistantMessage message = new AssistantMessage(text);
        ChatResponse chatResponse = new ChatResponse(List.of(new Generation(message)));
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenReturn(new ChatClientResponse(chatResponse, Map.of("k", "v")));
        return chain;
    }

    private static String text(ChatClientResponse response) {
        return response.chatResponse().getResult().getOutput().getText();
    }

    @Test
    @DisplayName("A compliant answer is returned unchanged (same response object)")
    void allowed() throws Exception {
        CallAdvisorChain chain = answering("{\"interestRate\":\"9%\"}");
        ChatClientResponse expected = chain.nextCall(request("LOAN_OFFER"));

        ChatClientResponse response = advisor(EnforcementMode.SOFT_REPAIR, null)
                .adviseCall(request("LOAN_OFFER"), chain);

        assertThat(response).isSameAs(expected);
    }

    @Test
    @DisplayName("HARD_REJECT blocks a non-compliant answer with the failed rules")
    void blocked() {
        assertThatThrownBy(() -> advisor(EnforcementMode.HARD_REJECT, null)
                .adviseCall(request("LOAN_OFFER"), answering("{\"interestRate\":\"25%\"}")))
                .isInstanceOf(ComplianceViolationException.class)
                .satisfies(e -> {
                    ComplianceViolationException cve = (ComplianceViolationException) e;
                    assertThat(cve.getIntent()).isEqualTo("LOAN_OFFER");
                    assertThat(cve.getViolations()).extracting("ruleId").containsExactly("max-interest-rate");
                });
    }

    @Test
    @DisplayName("SOFT_REPAIR returns the repaired answer and keeps the response context")
    void repaired() throws Exception {
        ChatClientResponse response = advisor(EnforcementMode.SOFT_REPAIR, null)
                .adviseCall(request("LOAN_OFFER"), answering("{\"interestRate\":\"25%\"}"));

        assertThat(text(response)).contains("18").doesNotContain("25");
        assertThat(response.context()).containsEntry("k", "v");
    }

    @Test
    @DisplayName("allowRepair=false turns repair off: SOFT_REPAIR blocks")
    void repairOff() throws Exception {
        NsaiGateAdvisor noRepair = new NsaiGateAdvisor(
                new GateEnforcer(List.of(localRules()), config(EnforcementMode.SOFT_REPAIR)),
                null, LocalRuleConnector.SOURCE_ID, false);

        assertThatThrownBy(() -> noRepair.adviseCall(request("LOAN_OFFER"), answering("{\"interestRate\":\"25%\"}")))
                .isInstanceOf(ComplianceViolationException.class)
                .hasMessageContaining("could not be repaired");
    }

    @Test
    @DisplayName("The default intent applies when the call sets none; the call's intent wins")
    void defaultIntent() throws Exception {
        NsaiGateAdvisor advisor = advisor(EnforcementMode.HARD_REJECT, "LOAN_OFFER");

        assertThatThrownBy(() -> advisor.adviseCall(request(null), answering("{\"interestRate\":\"25%\"}")))
                .isInstanceOf(ComplianceViolationException.class);
        // An intent the rules do not know is denied (unknownIntent: deny is the default)
        assertThatThrownBy(() -> advisor.adviseCall(request("CREDIT_CARD_OFFER"), answering("{\"interestRate\":\"9%\"}")))
                .isInstanceOf(ComplianceViolationException.class)
                .satisfies(e -> assertThat(((ComplianceViolationException) e).getViolations())
                        .extracting("ruleId").containsExactly("unknown-intent"));
    }

    @Test
    @DisplayName("No intent at all fails before the model is called")
    void noIntent() throws Exception {
        CallAdvisorChain chain = mock(CallAdvisorChain.class);

        assertThatThrownBy(() -> advisor(EnforcementMode.SOFT_REPAIR, null).adviseCall(request(null), chain))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NsaiGateAdvisor.INTENT");
        verifyNoInteractions(chain);
    }

    @Test
    @DisplayName("An empty answer or a missing response fails closed")
    void emptyAnswer() throws Exception {
        NsaiGateAdvisor advisor = advisor(EnforcementMode.SOFT_REPAIR, "LOAN_OFFER");

        assertThatThrownBy(() -> advisor.adviseCall(request(null), answering("  ")))
                .isInstanceOf(ComplianceViolationException.class)
                .hasMessageContaining("no text");

        CallAdvisorChain noResponse = mock(CallAdvisorChain.class);
        when(noResponse.nextCall(any())).thenReturn(new ChatClientResponse(null, Map.of()));
        assertThatThrownBy(() -> advisor.adviseCall(request(null), noResponse))
                .isInstanceOf(ComplianceViolationException.class);
    }

    @Test
    @DisplayName("An unknown rule source fails closed, and a connector error propagates")
    void connectorProblems() throws Exception {
        NsaiGateAdvisor typo = new NsaiGateAdvisor(
                new GateEnforcer(List.of(localRules()), config(EnforcementMode.SOFT_REPAIR)),
                "LOAN_OFFER", "LOCAL_RULEZ", true);
        assertThatThrownBy(() -> typo.adviseCall(request(null), answering("{\"interestRate\":\"9%\"}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LOCAL_RULEZ");

        SymbolicConnector broken = mock(SymbolicConnector.class);
        when(broken.getSourceIdentifier()).thenReturn("BROKEN");
        when(broken.evaluate(anyString(), anyString(), anyMap())).thenThrow(new IllegalStateException("rule store down"));
        NsaiGateAdvisor advisor = new NsaiGateAdvisor(
                new GateEnforcer(List.of(broken), config(EnforcementMode.SOFT_REPAIR)), "LOAN_OFFER", "BROKEN", true);
        assertThatThrownBy(() -> advisor.adviseCall(request(null), answering("{\"interestRate\":\"9%\"}")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("rule store down");
        verify(broken, never()).repair(anyString(), anyString(), any(), anyMap());
    }

    @Test
    @DisplayName("Streaming fails closed without calling the model")
    void streamingFailsClosed() throws Exception {
        StreamAdvisorChain chain = mock(StreamAdvisorChain.class);

        var flux = advisor(EnforcementMode.SOFT_REPAIR, null).adviseStream(request("LOAN_OFFER"), chain);

        assertThatThrownBy(flux::blockFirst)
                .isInstanceOf(ComplianceViolationException.class)
                .hasMessageContaining(".call()");
        verifyNoInteractions(chain);
    }

    @Test
    @DisplayName("Runs first (outermost) by default")
    void order() throws Exception {
        NsaiGateAdvisor advisor = advisor(EnforcementMode.SOFT_REPAIR, null);
        assertThat(advisor.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
        assertThat(advisor.getName()).isEqualTo("NsaiGateAdvisor");
    }
}
