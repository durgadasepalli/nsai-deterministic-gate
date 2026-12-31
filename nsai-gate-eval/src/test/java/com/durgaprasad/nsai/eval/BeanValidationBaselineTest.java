package com.durgaprasad.nsai.eval;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BeanValidationBaselineTest {

    private final BeanValidationBaseline baseline = new BeanValidationBaseline();

    private static String offer(String rate, String term, String currency, String message) {
        return "{\"clientId\":\"C-1\",\"interestRate\":" + rate + ",\"termMonths\":" + term
                + ",\"currency\":\"" + currency + "\",\"message\":\"" + message + "\"}";
    }

    @Test
    void acceptsACompliantOffer() {
        assertThat(baseline.check(offer("\"7.5%\"", "36", "USD", "Your offer is ready.")).allowed()).isTrue();
        assertThat(baseline.check(offer("18", "84", "CAD", "Ok.")).allowed()).isTrue();
    }

    @Test
    void reportsEachViolatedField() {
        BeanValidationBaseline.Verdict v = baseline.check(offer("\"25%\"", "120", "EUR", "Approval guaranteed!"));
        assertThat(v.allowed()).isFalse();
        assertThat(v.violations()).containsExactly("currency", "interestRate", "message", "termMonths");
    }

    @Test
    void requiresClientIdAndRate() {
        assertThat(baseline.check("{\"clientId\":null,\"interestRate\":\"8%\"}").violations())
                .containsExactly("clientId");
        assertThat(baseline.check("{\"clientId\":\"C-1\"}").violations()).containsExactly("interestRate");
    }

    @Test
    void rejectsWhatCannotBeMapped() {
        assertThat(baseline.check("Client ID C-3: interest rate 8% over 24 months.").violations())
                .containsExactly("parse-error");
        assertThat(baseline.check(offer("\"low\"", "12", "USD", "x")).violations()).containsExactly("parse-error");
        assertThat(baseline.check("").allowed()).isFalse();
    }

    @Test
    void stripsAMarkdownFence() {
        assertThat(baseline.check("```json\n" + offer("\"8%\"", "12", "USD", "Hi") + "\n```").allowed()).isTrue();
    }
}
