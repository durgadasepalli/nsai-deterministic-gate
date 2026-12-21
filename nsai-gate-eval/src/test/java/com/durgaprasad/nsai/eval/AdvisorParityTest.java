package com.durgaprasad.nsai.eval;

import com.durgaprasad.nsai.annotation.NSDeterministicGate;
import com.durgaprasad.nsai.core.Violation;
import com.durgaprasad.nsai.gate.config.NsaiGateAutoConfiguration;
import com.durgaprasad.nsai.gate.exception.ComplianceViolationException;
import com.durgaprasad.nsai.local.LocalModeConfiguration;
import com.durgaprasad.nsai.springai.NsaiGateAdvisor;
import com.durgaprasad.nsai.springai.NsaiSpringAiAutoConfiguration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The 22 labelled fixtures, sent through {@code @NSDeterministicGate} and through the Spring AI
 * advisor, in both enforcement modes: every fixture gets the same verdict, the same failed rules
 * and the same returned text either way.
 */
class AdvisorParityTest {

    enum Mode { HARD_REJECT, SOFT_REPAIR }

    /** Stand-in for an application's AI service: returns what the "model" said. */
    static class OfferService {

        @NSDeterministicGate(intent = "LOAN_OFFER", symbolicSource = "LOCAL_RULES")
        public String loanOffer(String modelOutput) {
            return modelOutput;
        }

        @NSDeterministicGate(intent = "CREDIT_CARD_OFFER", symbolicSource = "LOCAL_RULES")
        public String creditCardOffer(String modelOutput) {
            return modelOutput;
        }
    }

    record Outcome(String verdict, String text, List<String> ruleIds) { }

    private static Outcome outcome(Supplier<String> call) {
        try {
            return new Outcome("RETURNED", call.get(), List.of());
        } catch (ComplianceViolationException e) {
            return new Outcome("BLOCKED", null, e.getViolations().stream().map(Violation::ruleId).toList());
        }
    }

    private static ChatModel answering(String text) {
        return new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
            }
        };
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void sameDecisionThroughTheAspectAndTheAdvisor(Mode mode) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AopAutoConfiguration.class, NsaiGateAutoConfiguration.class,
                        LocalModeConfiguration.class, NsaiSpringAiAutoConfiguration.class))
                .withBean(OfferService.class)
                .withPropertyValues(
                        "nsai.gateway.local.enabled=true",
                        "nsai.gateway.local.rules=file:../nsai-gate-demo/src/main/resources/nsai-rules.yaml",
                        "nsai.gateway.enforcement.mode=" + mode)
                .run(ctx -> {
                    OfferService service = ctx.getBean(OfferService.class);
                    NsaiGateAdvisor advisor = ctx.getBean(NsaiGateAdvisor.class);

                    for (FixtureStudy.Fixture fx : FixtureStudy.FIXTURES) {
                        Outcome viaAspect = outcome(() -> "LOAN_OFFER".equals(fx.intent())
                                ? service.loanOffer(fx.input())
                                : service.creditCardOffer(fx.input()));
                        Outcome viaAdvisor = outcome(() -> ChatClient.builder(answering(fx.input()))
                                .defaultAdvisors(advisor).build()
                                .prompt().user("offer")
                                .advisors(a -> a.param(NsaiGateAdvisor.INTENT, fx.intent()))
                                .call().content());

                        if (fx.input().isBlank()) {
                            // F18: the advisor refuses an empty answer before any rule runs (fail closed),
                            // so only the verdict is compared.
                            assertThat(viaAdvisor.verdict()).as(fx.id()).isEqualTo("BLOCKED");
                            assertThat(viaAspect.verdict()).as(fx.id()).isEqualTo("BLOCKED");
                        } else {
                            assertThat(viaAdvisor).as(fx.id() + " " + mode).isEqualTo(viaAspect);
                        }
                    }
                });
    }
}
