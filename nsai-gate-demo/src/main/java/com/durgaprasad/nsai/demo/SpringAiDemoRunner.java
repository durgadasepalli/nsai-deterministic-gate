package com.durgaprasad.nsai.demo;

import com.durgaprasad.nsai.core.Violation;
import com.durgaprasad.nsai.gate.config.EnforcementConfig;
import com.durgaprasad.nsai.gate.exception.ComplianceViolationException;
import com.durgaprasad.nsai.llm.LlmClient;
import com.durgaprasad.nsai.llm.LlmException;
import com.durgaprasad.nsai.springai.NsaiGateAdvisor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.PrintStream;

/**
 * The same three loan requests as {@link LocalDemoRunner}, sent through a Spring AI
 * {@link ChatClient} with {@link NsaiGateAdvisor} instead of an annotated method.
 * Run with the profiles {@code local,spring-ai}.
 */
@Component
@Profile("spring-ai")
public class SpringAiDemoRunner implements CommandLineRunner {

    private final ChatClient chatClient;
    private final LlmClient llmClient;
    private final EnforcementConfig enforcementConfig;
    private final PrintStream out;

    @Autowired
    public SpringAiDemoRunner(LlmClient llmClient, NsaiGateAdvisor nsaiGateAdvisor,
                              EnforcementConfig enforcementConfig) {
        this(llmClient, nsaiGateAdvisor, enforcementConfig, System.out);
    }

    SpringAiDemoRunner(LlmClient llmClient, NsaiGateAdvisor nsaiGateAdvisor, EnforcementConfig enforcementConfig,
                       PrintStream out) {
        this.chatClient = ChatClient.builder(new LlmClientChatModel(llmClient))
                .defaultAdvisors(nsaiGateAdvisor)
                .build();
        this.llmClient = llmClient;
        this.enforcementConfig = enforcementConfig;
        this.out = out;
    }

    @Override
    public void run(String... args) {
        out.println();
        out.println("=== nsai-deterministic-gate | Spring AI demo (ChatClient + NsaiGateAdvisor) ===");
        out.printf("LLM: %s | enforcement: %s%n%n", llmClient.name(), enforcementConfig.getMode());

        int n = 1;
        for (String request : LocalDemoRunner.SAMPLE_REQUESTS) {
            out.printf("[%d] %s%n", n++, request);
            try {
                String result = chatClient.prompt()
                        .user(LoanOfferAssistant.PROMPT_TEMPLATE.formatted(request))
                        .advisors(a -> a.param(NsaiGateAdvisor.INTENT, "LOAN_OFFER"))
                        .call()
                        .content();
                out.println("    ALLOWED -> " + (result == null ? "" : result.replaceAll("\\s+", " ").trim()));
            } catch (ComplianceViolationException e) {
                out.println("    BLOCKED");
                for (Violation v : e.getViolations()) {
                    out.println("      - " + v);
                }
            } catch (LlmException e) {
                out.println("    LLM ERROR -> " + e.getMessage());
            }
            out.println();
        }
        out.println("==============================================================================");
    }
}
