package com.durgaprasad.nsai.springai;

import com.durgaprasad.nsai.gate.GateEnforcer;
import com.durgaprasad.nsai.gate.config.EnforcementConfig;
import com.durgaprasad.nsai.gate.config.NsaiGateAutoConfiguration;
import com.durgaprasad.nsai.gate.exception.ComplianceViolationException;
import com.durgaprasad.nsai.graph.GraphRulesConfiguration;
import com.durgaprasad.nsai.local.LocalModeConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientCustomizer;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What an application with Spring AI on its classpath gets from the starter. */
class NsaiSpringAiAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NsaiGateAutoConfiguration.class, LocalModeConfiguration.class,
                    GraphRulesConfiguration.class, NsaiSpringAiAutoConfiguration.class));

    private final ApplicationContextRunner withLocalRules = runner.withPropertyValues(
            "nsai.gateway.local.enabled=true",
            "nsai.gateway.local.rules=classpath:rules/minimal-rules.yaml",
            "nsai.gateway.spring-ai.default-intent=LOAN_OFFER");

    /** A chat model that always gives the same answer. */
    static ChatModel answering(String text) {
        return new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
            }
        };
    }

    @Test
    @DisplayName("The Spring AI auto-configuration is registered with Spring Boot")
    void registered() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()))
                .contains(NsaiSpringAiAutoConfiguration.class.getName());
    }

    @Test
    @DisplayName("With Spring AI on the classpath: one advisor, not added to clients by default")
    void advisorByDefault() {
        runner.run(ctx -> {
            assertThat(ctx).hasSingleBean(NsaiGateAdvisor.class);
            assertThat(ctx).doesNotHaveBean(ChatClientCustomizer.class);
        });
    }

    @Test
    @DisplayName("Without Spring AI on the classpath: no advisor, the gate still works")
    void noSpringAi() {
        runner.withClassLoader(new FilteredClassLoader(ChatClient.class))
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).doesNotHaveBean(NsaiGateAdvisor.class);
                });
    }

    @Test
    @DisplayName("nsai.gateway.spring-ai.enabled=false turns the advisor off")
    void disabled() {
        runner.withPropertyValues("nsai.gateway.spring-ai.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(NsaiGateAdvisor.class));
    }

    @Test
    @DisplayName("register-default=true adds a ChatClientCustomizer")
    void registerDefault() {
        runner.withPropertyValues("nsai.gateway.spring-ai.register-default=true")
                .run(ctx -> assertThat(ctx).hasSingleBean(ChatClientCustomizer.class));
    }

    @Test
    @DisplayName("An application can replace the advisor")
    void replaceable() {
        NsaiGateAdvisor custom = new NsaiGateAdvisor(new GateEnforcer(List.of(), new EnforcementConfig()),
                "MY_INTENT", "LOCAL_RULES", false);
        runner.withBean(NsaiGateAdvisor.class, () -> custom)
                .run(ctx -> assertThat(ctx.getBean(NsaiGateAdvisor.class)).isSameAs(custom));
    }

    @Test
    @DisplayName("End to end through ChatClient: allowed, repaired (SOFT_REPAIR), blocked (HARD_REJECT)")
    void endToEnd() {
        withLocalRules.run(ctx -> {
            NsaiGateAdvisor advisor = ctx.getBean(NsaiGateAdvisor.class);

            String allowed = ChatClient.builder(answering("{\"interestRate\":\"9%\"}")).defaultAdvisors(advisor)
                    .build().prompt().user("offer").call().content();
            assertThat(allowed).contains("9%");

            String repaired = ChatClient.builder(answering("{\"interestRate\":\"25%\"}")).defaultAdvisors(advisor)
                    .build().prompt().user("offer").call().content();
            assertThat(repaired).contains("18").doesNotContain("25");
        });

        withLocalRules.withPropertyValues("nsai.gateway.enforcement.mode=HARD_REJECT").run(ctx -> {
            ChatClient client = ChatClient.builder(answering("{\"interestRate\":\"25%\"}"))
                    .defaultAdvisors(ctx.getBean(NsaiGateAdvisor.class)).build();

            assertThatThrownBy(() -> client.prompt().user("offer").call().content())
                    .isInstanceOf(ComplianceViolationException.class)
                    .hasMessageContaining("max-interest-rate");
            // The per-call intent overrides the default one
            assertThatThrownBy(() -> client.prompt().user("offer")
                    .advisors(a -> a.param(NsaiGateAdvisor.INTENT, "CREDIT_CARD_OFFER")).call().content())
                    .isInstanceOf(ComplianceViolationException.class)
                    .hasMessageContaining("unknown-intent");
        });
    }
}
