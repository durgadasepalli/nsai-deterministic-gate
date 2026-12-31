package com.durgaprasad.nsai.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RepairConsistencyTest {

    private static final List<RepairChange> RATE_25_TO_18 =
            List.of(new RepairChange("max-interest-rate", "interestRate", "25%", "18%"));

    @Test
    @DisplayName("A message that still quotes the original rate is stale")
    void staleMessage() {
        String repaired = "{\"interestRate\":\"18%\",\"message\":\"Your rate is 25%.\"}";
        assertThat(RepairConsistency.staleValues(repaired, RATE_25_TO_18)).hasSize(1)
                .first().asString().contains("25%");
    }

    @Test
    @DisplayName("Written differently (25.0) still counts; the repaired field itself is ignored")
    void numberFormats() {
        String repaired = "{\"interestRate\":18,\"message\":\"An interest rate of 25.0% applies.\"}";
        List<RepairChange> change = List.of(new RepairChange("max-interest-rate", "interestRate", "25.0", "18"));
        assertThat(RepairConsistency.staleValues(repaired, change)).hasSize(1);
        assertThat(RepairConsistency.staleValues("{\"interestRate\":\"18%\"}", RATE_25_TO_18)).isEmpty();
    }

    @Test
    @DisplayName("Consistent repairs pass; other numeric fields and different numbers are not prose")
    void consistent() {
        assertThat(RepairConsistency.staleValues(
                "{\"interestRate\":\"18%\",\"termMonths\":25,\"message\":\"Offer for 12 months at 18%.\"}",
                RATE_25_TO_18)).isEmpty();
        assertThat(RepairConsistency.staleValues(
                "{\"interestRate\":\"18%\",\"message\":\"Rate 125% is not 25.5% or 2.5%.\"}",
                RATE_25_TO_18)).isEmpty();
    }

    @Test
    @DisplayName("Nested fields, text around the JSON and plain-text answers are all checked")
    void otherShapes() {
        List<RepairChange> nested = List.of(new RepairChange("max-interest-rate", "offer.rate", "25%", "18%"));
        assertThat(RepairConsistency.staleValues(
                "{\"offer\":{\"rate\":\"18%\",\"note\":\"was 25%\"}}", nested)).hasSize(1);
        assertThat(RepairConsistency.staleValues(
                "Here is the offer (25%):\n{\"interestRate\":\"18%\"}", RATE_25_TO_18)).hasSize(1);
        assertThat(RepairConsistency.staleValues(
                "Interest rate 18% for 24 months. Earlier we said 25%.", RATE_25_TO_18)).hasSize(1);
        assertThat(RepairConsistency.staleValues("Interest rate 18% for 24 months.", RATE_25_TO_18)).isEmpty();
    }

    @Test
    @DisplayName("Thousands separators are one number: $15,000 is not a stale 0% rate")
    void thousandsSeparators() {
        List<RepairChange> zeroToThree = List.of(new RepairChange("max-interest-rate", "interestRate", "0.0%", "3%"));
        assertThat(RepairConsistency.staleValues(
                "{\"interestRate\":\"3%\",\"message\":\"A loan of $15,000 over 12 months.\"}", zeroToThree)).isEmpty();
        assertThat(RepairConsistency.staleValues(
                "{\"interestRate\":\"3%\",\"message\":\"Rates of 5,25 or 0% apply.\"}", zeroToThree)).hasSize(1);
    }

    @Test
    void nothingToCheck() {
        assertThat(RepairConsistency.staleValues(null, RATE_25_TO_18)).isEmpty();
        assertThat(RepairConsistency.staleValues("{}", null)).isEmpty();
        assertThat(RepairConsistency.staleValues("{\"a\":\"x\"}",
                List.of(new RepairChange("r", "f", "high", "low")))).isEmpty();
    }
}
