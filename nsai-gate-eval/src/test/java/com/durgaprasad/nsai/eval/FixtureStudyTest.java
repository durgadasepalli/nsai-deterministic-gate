package com.durgaprasad.nsai.eval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FixtureStudyTest {

    private static final Path SHIPPED_RULES = Path.of("../nsai-gate-demo/src/main/resources/nsai-rules.yaml");

    @Test
    void suiteHasTwentyTwoLabelledCasesWithUniqueIds() {
        assertThat(FixtureStudy.FIXTURES).hasSize(22);
        assertThat(FixtureStudy.FIXTURES.stream().map(FixtureStudy.Fixture::id).distinct()).hasSize(22);
        assertThat(FixtureStudy.FIXTURES.stream().filter(f -> !f.expected().isEmpty())).hasSize(17);
        assertThat(FixtureStudy.FIXTURES.stream().filter(FixtureStudy.Fixture::repairable)).hasSize(5);
    }

    @Test
    void everyFixtureFailsExactlyTheExpectedRules(@TempDir Path dir) throws Exception {
        List<FixtureStudy.Result> results = FixtureStudy.functional(
                FixtureStudy.connector(SHIPPED_RULES), dir.resolve("functional.tsv"));

        assertThat(results).allSatisfy(r ->
                assertThat(r.observed()).as(r.fixture().id()).isEqualTo(r.fixture().expected()));
        assertThat(results).allSatisfy(r ->
                assertThat(r.repaired()).as(r.fixture().id() + " repaired").isEqualTo(r.fixture().repairable()));
        assertThat(results).filteredOn(FixtureStudy.Result::repaired)
                .allSatisfy(r -> assertThat(r.recheckValid()).isTrue());
        assertThat(Files.readAllLines(dir.resolve("functional.tsv"))).hasSize(23);
        // Strict repair: only F21 (the message repeats the original 25%) keeps a stale value
        assertThat(results).filteredOn(FixtureStudy.Result::staleAfterRepair)
                .extracting(r -> r.fixture().id()).containsExactly("F21");
    }

    @Test
    void knownLimitsStayVisible() throws Exception {
        var connector = FixtureStudy.connector(SHIPPED_RULES);
        // Not JSON, but the text patterns find compliant values, so it passes
        assertThat(FixtureStudy.check(connector, FixtureStudy.FIXTURES.get(13)).observed()).isEmpty();
        // The rate field is clamped to 18%, the message still says 25%
        FixtureStudy.Result conflicting = FixtureStudy.check(connector, FixtureStudy.FIXTURES.get(20));
        assertThat(conflicting.repairedOutput()).contains("\"interestRate\":\"18%\"").contains("25%");
    }

    @Test
    void timingSummaryUsesBatchMeansAndNearestRankP95() {
        List<String> lines = new java.util.ArrayList<>(List.of("fork,round,path,items,nanos"));
        for (int i = 1; i <= 20; i++) {
            lines.add("1," + i + ",raw,1000," + (i * 1000L)); // batch means 1..20 ns/item = 0.001..0.020 us
        }
        TimingSummary.Stats s = TimingSummary.summarise(lines).get("raw");
        assertThat(s.batches()).isEqualTo(20);
        assertThat(s.medianMicros()).isEqualTo(0.0105, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(s.p95Micros()).isEqualTo(0.019, org.assertj.core.data.Offset.offset(1e-9));
    }
}
