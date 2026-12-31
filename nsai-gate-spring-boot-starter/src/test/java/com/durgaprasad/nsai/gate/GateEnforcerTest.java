package com.durgaprasad.nsai.gate;

import com.durgaprasad.nsai.gate.config.EnforcementConfig;
import com.durgaprasad.nsai.gate.config.EnforcementMode;
import com.durgaprasad.nsai.gate.exception.ComplianceViolationException;
import com.durgaprasad.nsai.local.LocalRuleConnector;
import com.durgaprasad.nsai.local.rules.RuleEvaluator;
import com.durgaprasad.nsai.local.rules.RuleSetLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GateEnforcerTest {

    private static final String STALE = "{\"interestRate\":\"25%\",\"message\":\"Your rate is 25%.\"}";
    private static final String CLEAN = "{\"interestRate\":\"25%\",\"message\":\"Here is your offer.\"}";

    private static GateEnforcer enforcer(boolean strict) throws Exception {
        EnforcementConfig config = new EnforcementConfig();
        config.setMode(EnforcementMode.SOFT_REPAIR);
        config.setStrictRepair(strict);
        try (InputStream in = GateEnforcerTest.class.getResourceAsStream("/rules/minimal-rules.yaml")) {
            return new GateEnforcer(List.of(new LocalRuleConnector(
                    new RuleEvaluator(RuleSetLoader.load(in, "minimal-rules.yaml")))), config);
        }
    }

    @Test
    void strictRepairIsOnByDefault() {
        assertThat(new EnforcementConfig().isStrictRepair()).isTrue();
    }

    @Test
    @DisplayName("Strict repair rejects a repair that leaves the original rate in the message")
    void strictRejectsStaleRepair() throws Exception {
        assertThatThrownBy(() -> enforcer(true).enforce("LOAN_OFFER", "LOCAL_RULES", STALE, true, "test"))
                .isInstanceOf(ComplianceViolationException.class)
                .hasMessageContaining("could not be repaired consistently")
                .satisfies(e -> assertThat(((ComplianceViolationException) e).getViolations())
                        .extracting("ruleId")
                        .containsExactly("max-interest-rate", GateEnforcer.STALE_REPAIR_RULE_ID));
    }

    @Test
    @DisplayName("Strict repair still returns a consistent repair")
    void strictKeepsConsistentRepair() throws Exception {
        String repaired = enforcer(true).enforce("LOAN_OFFER", "LOCAL_RULES", CLEAN, true, "test");
        assertThat(repaired).contains("18%").doesNotContain("25");
    }

    @Test
    @DisplayName("strict-repair=false restores the 1.7 behaviour: only the checked field is repaired")
    void lenientRepair() throws Exception {
        String repaired = enforcer(false).enforce("LOAN_OFFER", "LOCAL_RULES", STALE, true, "test");
        assertThat(repaired).contains("\"interestRate\":\"18%\"").contains("Your rate is 25%.");
    }
}
