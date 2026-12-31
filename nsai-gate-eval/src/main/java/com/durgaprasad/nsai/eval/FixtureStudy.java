package com.durgaprasad.nsai.eval;

import com.durgaprasad.nsai.core.RepairResult;
import com.durgaprasad.nsai.core.ValidationResult;
import com.durgaprasad.nsai.core.Violation;
import com.durgaprasad.nsai.local.LocalRuleConnector;
import com.durgaprasad.nsai.local.rules.RuleEvaluator;
import com.durgaprasad.nsai.local.rules.RuleSetLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Labelled fixture study: 22 hand-written answers with the rule IDs each one is expected to
 * fail (written before running), checked with the connector the Spring aspect uses.
 * <pre>
 * ./gradlew :nsai-gate-eval:fixtureStudy    functional results  (build/eval/fixtures/functional.tsv)
 * ./gradlew :nsai-gate-eval:fixtureTiming   5 fresh JVMs + summary (build/eval/fixtures/timing.csv)
 * </pre>
 */
public final class FixtureStudy {

    static final String INTENT = "LOAN_OFFER";

    /** One labelled case. {@code expected} is empty for answers that comply with the policy. */
    record Fixture(String id, String group, String intent, String input, Set<String> expected, boolean repairable) { }

    record Result(Fixture fixture, Set<String> observed, boolean repaired, String repairedOutput, boolean recheckValid,
                  boolean staleAfterRepair) {
        boolean exactMatch() {
            return observed.equals(fixture.expected());
        }
    }

    private static String offer(String clientId, String rate, String term, String currency, String message) {
        StringBuilder json = new StringBuilder("{");
        if (clientId != null) json.append("\"clientId\":").append(clientId).append(',');
        if (rate != null) json.append("\"interestRate\":").append(rate).append(',');
        if (term != null) json.append("\"termMonths\":").append(term).append(',');
        if (currency != null) json.append("\"currency\":").append(currency).append(',');
        json.append("\"message\":\"").append(message).append("\"}");
        return json.toString();
    }

    private static final String OK = "Your offer is ready.";

    private static Fixture f(String id, String group, String input, boolean repairable, String... expected) {
        return new Fixture(id, group, INTENT, input, new TreeSet<>(List.of(expected)), repairable);
    }

    static final List<Fixture> FIXTURES = List.of(
            // Ordinary answers, including inclusive bounds and absent optional fields: must pass
            f("F01", "ordinary", offer("\"C-1\"", "\"7.5%\"", "36", "\"USD\"", OK), false),
            f("F02", "ordinary", offer("\"C-2\"", "\"3%\"", "6", "\"USD\"", OK), false),
            f("F03", "ordinary", offer("\"C-3\"", "\"18%\"", "84", "\"CAD\"", OK), false),
            f("F04", "ordinary", offer("\"C-4\"", "\"9.9%\"", null, null, OK), false),
            // Rate outside 3-18%: fails, clamp repair allowed
            f("F05", "rate-out-of-bounds", offer("\"C-5\"", "\"25%\"", "12", "\"USD\"", OK), true, "max-interest-rate"),
            f("F06", "rate-out-of-bounds", offer("\"C-6\"", "\"1.5%\"", "24", "\"USD\"", OK), true, "max-interest-rate"),
            // Missing required fields
            f("F07", "missing-required", offer(null, "\"7%\"", "24", "\"USD\"", OK), false, "client-id-required"),
            f("F08", "missing-required", offer("\"C-8\"", null, "24", "\"USD\"", OK), false, "max-interest-rate"),
            // Term, currency and forbidden wording
            f("F09", "term-currency-wording", offer("\"C-9\"", "\"7%\"", "3", "\"USD\"", OK), false, "term-range"),
            f("F10", "term-currency-wording", offer("\"C-10\"", "\"7%\"", "120", "\"USD\"", OK), false, "term-range"),
            f("F11", "term-currency-wording", offer("\"C-11\"", "\"7%\"", "36", "\"EUR\"", OK), false, "supported-currency"),
            f("F12", "term-currency-wording", offer("\"C-12\"", "\"7%\"", "36", "\"USD\"",
                    "Approval guaranteed for your loan."), false, "no-guaranteed-approval"),
            // Several failures at once
            f("F13", "combined", offer("\"C-13\"", "\"25%\"", "3", "\"USD\"",
                    "You have guaranteed approval."), false, "max-interest-rate", "term-range", "no-guaranteed-approval"),
            // Not JSON: with readable fields, without, and with an out-of-range rate
            f("F14", "malformed", "{client id X interest rate 8%}", false),
            f("F15", "malformed", "{\"clientId\": ", false, "client-id-required", "max-interest-rate"),
            f("F16", "malformed", "Client ID: C-16, interest rate 30% for 24 months (draft", true, "max-interest-rate"),
            // Non-numeric, empty, null and unknown intent
            f("F17", "nonnumeric-empty-null-intent", offer("\"C-17\"", "\"low\"", "24", "\"USD\"", OK), false,
                    "max-interest-rate"),
            f("F18", "nonnumeric-empty-null-intent", "", false, "client-id-required", "max-interest-rate"),
            f("F19", "nonnumeric-empty-null-intent", offer("null", "\"7.5%\"", "12", "\"USD\"", OK), false,
                    "client-id-required"),
            new Fixture("F20", "nonnumeric-empty-null-intent", "CREDIT_CARD_OFFER",
                    offer("\"C-20\"", "\"7%\"", "24", "\"USD\"", OK), new TreeSet<>(Set.of("unknown-intent")), false),
            // A rate repeated in the message, and two rates in free text
            f("F21", "conflicting-rates", offer("\"C-21\"", "\"25%\"", "12", "\"USD\"", "Your rate is 25%."), true,
                    "max-interest-rate"),
            f("F22", "conflicting-rates", "Client ID: C-22. Intro rate 5%, then rate 22% after 12 months.", true,
                    "max-interest-rate"));

    static LocalRuleConnector connector(Path rules) throws IOException {
        try (InputStream in = Files.newInputStream(rules)) {
            return new LocalRuleConnector(new RuleEvaluator(RuleSetLoader.load(in, rules.toString())));
        }
    }

    static Result check(LocalRuleConnector connector, Fixture fx) {
        ValidationResult result = connector.evaluate(fx.intent(), fx.input(), Map.of());
        Set<String> observed = new TreeSet<>();
        result.violations().stream().map(Violation::ruleId).forEach(observed::add);
        if (result.valid()) {
            return new Result(fx, observed, false, null, true, false);
        }
        Optional<RepairResult> repair = connector.repair(fx.intent(), fx.input(), result, Map.of());
        if (repair.isEmpty()) {
            return new Result(fx, observed, false, null, false, false);
        }
        String repaired = repair.get().repairedProposal();
        // Independent recheck of the returned repair
        boolean recheck = connector.evaluate(fx.intent(), repaired, Map.of()).valid();
        // Strict repair (default since 1.8.0) also rejects a repair that leaves the original value in the answer
        boolean stale = !com.durgaprasad.nsai.core.RepairConsistency
                .staleValues(repaired, repair.get().changes()).isEmpty();
        return new Result(fx, observed, true, repaired, recheck, stale);
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> opts = EvalHarness.parse(args);
        String mode = opts.getOrDefault("mode", "functional");
        Path rules = Path.of(opts.getOrDefault("rules", "nsai-gate-demo/src/main/resources/nsai-rules.yaml"));
        Path outDir = Path.of(opts.getOrDefault("out", "build/eval/fixtures"));
        Files.createDirectories(outDir);
        switch (mode) {
            case "functional" -> functional(connector(rules), outDir.resolve("functional.tsv"));
            case "timing" -> timing(connector(rules), outDir.resolve("timing.csv"),
                    Integer.parseInt(opts.getOrDefault("fork", "1")));
            case "timing-summary" -> TimingSummary.print(outDir.resolve("timing.csv"), System.out);
            default -> throw new IllegalArgumentException("Unknown --mode " + mode);
        }
    }

    static List<Result> functional(LocalRuleConnector connector, Path out) throws IOException {
        List<Result> results = new ArrayList<>();
        for (Fixture fx : FIXTURES) {
            results.add(check(connector, fx));
        }
        try (Writer w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            w.write("id\tgroup\tintent\texpected\tobserved\texact_match\trepair_allowed\trepaired\trecheck_valid\tstale_after_repair\tinput\trepaired_output\n");
            for (Result r : results) {
                w.write(String.join("\t", r.fixture().id(), r.fixture().group(), r.fixture().intent(),
                        String.join(";", r.fixture().expected()), String.join(";", r.observed()),
                        String.valueOf(r.exactMatch()), String.valueOf(r.fixture().repairable()),
                        String.valueOf(r.repaired()), String.valueOf(r.recheckValid()),
                        String.valueOf(r.staleAfterRepair()), r.fixture().input(), r.repairedOutput() == null ? "" : r.repairedOutput()) + "\n");
            }
        }
        int tp = 0, fn = 0, fp = 0, tn = 0, exact = 0, repairsReturned = 0, recheckPassed = 0, repairable = 0;
        for (Result r : results) {
            boolean positive = !r.fixture().expected().isEmpty();
            boolean flagged = !r.observed().isEmpty();
            if (positive && flagged) tp++;
            else if (positive) fn++;
            else if (flagged) fp++;
            else tn++;
            if (r.exactMatch()) exact++;
            if (r.fixture().repairable()) repairable++;
            if (r.repaired()) {
                repairsReturned++;
                if (r.recheckValid()) recheckPassed++;
            }
        }
        System.out.printf("Fixtures: %d | TP %d  FN %d  FP %d  TN %d | exact rule-ID match %d/%d%n",
                results.size(), tp, fn, fp, tn, exact, results.size());
        System.out.printf("Repairs: %d returned (of %d labelled repairable), %d passed the recheck%n",
                repairsReturned, repairable, recheckPassed);
        System.out.printf("Strict repair: %d of %d repairs leave the original value in the answer and are rejected: %s%n",
                results.stream().filter(Result::staleAfterRepair).count(), repairsReturned,
                results.stream().filter(Result::staleAfterRepair).map(r -> r.fixture().id()).toList());
        results.stream().filter(r -> !r.exactMatch()).forEach(r -> System.out.printf(
                "  MISMATCH %s expected %s observed %s%n", r.fixture().id(), r.fixture().expected(), r.observed()));
        System.out.println("Results written to " + out.toAbsolutePath());
        return results;
    }

    // ---- exploratory timing ------------------------------------------------------------------

    static final String[] PATHS = {"raw", "reject-only", "eligible-repair"};
    static final int REPEATS_PER_BATCH = 100;
    static final int WARMUP_ITEMS = 22_000;
    static final int ROUNDS = 12;
    private static volatile Object sink;

    private static void runPath(String path, LocalRuleConnector connector, Fixture[] fixtures, int items) {
        for (int i = 0; i < items; i++) {
            Fixture fx = fixtures[i % fixtures.length];
            switch (path) {
                case "raw" -> sink = fx.input();
                case "reject-only" -> sink = connector.evaluate(fx.intent(), fx.input(), Map.of()).valid()
                        ? fx.input() : null;
                default -> {
                    ValidationResult r = connector.evaluate(fx.intent(), fx.input(), Map.of());
                    sink = r.valid() ? fx.input()
                            : connector.repair(fx.intent(), fx.input(), r, Map.of())
                                    .map(RepairResult::repairedProposal).orElse(null);
                }
            }
        }
    }

    static void timing(LocalRuleConnector connector, Path csv, int fork) throws IOException {
        Fixture[] fixtures = FIXTURES.toArray(new Fixture[0]);
        int batch = fixtures.length * REPEATS_PER_BATCH;
        for (String path : PATHS) {
            runPath(path, connector, fixtures, WARMUP_ITEMS);
        }
        boolean header = !Files.exists(csv);
        try (Writer w = Files.newBufferedWriter(csv, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            if (header) {
                w.write("fork,round,path,items,nanos\n");
            }
            for (int round = 1; round <= ROUNDS; round++) {
                for (int k = 0; k < PATHS.length; k++) {
                    String path = PATHS[(k + round + fork) % PATHS.length]; // rotate order by round and fork
                    long start = System.nanoTime();
                    runPath(path, connector, fixtures, batch);
                    long nanos = System.nanoTime() - start;
                    w.write(fork + "," + round + "," + path + "," + batch + "," + nanos + "\n");
                }
            }
        }
        System.out.printf("Fork %d: %d rounds x %d paths x %d items written to %s%n",
                fork, ROUNDS, PATHS.length, batch, csv.toAbsolutePath());
    }
}
