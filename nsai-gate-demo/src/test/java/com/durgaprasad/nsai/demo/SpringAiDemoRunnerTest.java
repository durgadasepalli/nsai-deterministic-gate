package com.durgaprasad.nsai.demo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** The Spring AI demo with the mock LLM: one offer passes, two are blocked (HARD_REJECT in the local profile). */
@SpringBootTest
@ActiveProfiles({"local", "spring-ai"})
@ExtendWith(OutputCaptureExtension.class)
class SpringAiDemoRunnerTest {

    @Test
    void sendsTheSampleRequestsThroughTheAdvisor(CapturedOutput output) {
        assertThat(output)
                .contains("Spring AI demo (ChatClient + NsaiGateAdvisor)")
                .contains("ALLOWED -> {\"clientId\": \"CUST-1001\"")
                .contains("max-interest-rate")
                .contains("no-guaranteed-approval")
                .doesNotContain("local mode demo");
    }
}
