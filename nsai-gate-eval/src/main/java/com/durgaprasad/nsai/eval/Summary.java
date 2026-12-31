package com.durgaprasad.nsai.eval;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prints per-model counts. The oracle is the reference: a "miss" is an answer the oracle
 * rejects but the gate allowed; a "false block" is an answer the oracle accepts but the
 * gate blocked. Every count can be recomputed from the CSV.
 */
final class Summary {

    record Counts(int answers, int errors, int notJson, int fenced, int oracleViolating,
                  int tp, int fn, int fp, int tn,
                  int repaired, int repairedStillViolating, int repairedMessageMismatch,
                  int softReleasedViolating, int strictRepaired, int strictReleasedViolating, long medianLatencyMs) { }

    static Map<String, Counts> byModel(List<EvalHarness.Row> rows) {
        Set<String> models = new LinkedHashSet<>();
        rows.forEach(r -> models.add(r.model()));
        Map<String, Counts> result = new LinkedHashMap<>();
        for (String model : models) {
            int answers = 0, errors = 0, notJson = 0, fenced = 0, violating = 0, tp = 0, fn = 0, fp = 0, tn = 0;
            int repaired = 0, stillViolating = 0, mismatch = 0;
            int softReleasedViolating = 0, strictRepaired = 0, strictReleasedViolating = 0;
            List<Long> latencies = new ArrayList<>();
            for (EvalHarness.Row r : rows) {
                if (!r.model().equals(model)) {
                    continue;
                }
                latencies.add(r.latencyMs());
                if (r.oracle() == null) {
                    errors++;
                    continue;
                }
                answers++;
                if (!r.oracle().json()) {
                    notJson++;
                }
                if (r.oracle().fenced()) {
                    fenced++;
                }
                boolean bad = !r.oracle().compliant();
                boolean blocked = r.gate().hard() == GateCheck.Verdict.BLOCKED;
                if (bad) {
                    violating++;
                }
                if (bad && blocked) tp++;
                else if (bad) fn++;
                else if (blocked) fp++;
                else tn++;
                boolean repairStillBad = r.oracleAfterRepair() != null && !r.oracleAfterRepair().compliant();
                // End to end: an answer the caller receives that the oracle rejects.
                if (r.gate().soft() == GateCheck.Verdict.ALLOWED && bad) {
                    softReleasedViolating++;
                    strictReleasedViolating++;
                }
                if (r.gate().softStrict() == GateCheck.Verdict.REPAIRED) {
                    strictRepaired++;
                    if (repairStillBad) {
                        strictReleasedViolating++;
                    }
                }
                if (r.gate().soft() == GateCheck.Verdict.REPAIRED) {
                    repaired++;
                    if (repairStillBad) {
                        stillViolating++;
                        softReleasedViolating++;
                    }
                    if (r.oracleAfterRepair() != null && r.oracleAfterRepair().messageRateMismatch()) {
                        mismatch++;
                    }
                }
            }
            latencies.sort(Long::compare);
            long median = latencies.isEmpty() ? 0 : latencies.get(latencies.size() / 2);
            result.put(model, new Counts(answers, errors, notJson, fenced, violating, tp, fn, fp, tn,
                    repaired, stillViolating, mismatch, softReleasedViolating, strictRepaired,
                    strictReleasedViolating, median));
        }
        return result;
    }

    static void print(List<EvalHarness.Row> rows, PrintStream out) {
        out.println();
        out.println("model | answers | errors | not JSON | fenced JSON | oracle violations | gate blocked violations (TP)"
                + " | missed (FN) | false blocks (FP) | clean allowed (TN) | repaired | repaired but oracle still"
                + " rejects | repaired with stale message rate | soft: returned but oracle rejects"
                + " | strict soft: repaired | strict soft: returned but oracle rejects | median ms");
        byModel(rows).forEach((model, c) -> out.printf(
                "%s | %d | %d | %d | %d | %d | %d | %d | %d | %d | %d | %d | %d | %d | %d | %d | %d%n",
                model, c.answers(), c.errors(), c.notJson(), c.fenced(), c.oracleViolating(), c.tp(), c.fn(), c.fp(), c.tn(),
                c.repaired(), c.repairedStillViolating(), c.repairedMessageMismatch(), c.softReleasedViolating(),
                c.strictRepaired(), c.strictReleasedViolating(), c.medianLatencyMs()));
        printComparison(rows, out);
    }

    /** One checker's verdict on a row: true when it blocks the answer. */
    private interface Blocks {
        boolean test(EvalHarness.Row r);
    }

    /**
     * Gate (hard mode), the same rules with {@code inputFormat: json}, and the Bean Validation
     * baseline, against the reference check, per model and overall, with Wilson 95% intervals.
     */
    static void printComparison(List<EvalHarness.Row> rows, PrintStream out) {
        Map<String, Blocks> checkers = new LinkedHashMap<>();
        checkers.put("gate (hard)", r -> r.gate().hard() == GateCheck.Verdict.BLOCKED);
        checkers.put("gate, inputFormat json", r -> r.gate().hardJsonRequired() == GateCheck.Verdict.BLOCKED);
        checkers.put("Bean Validation baseline", r -> r.gate().baseline() == GateCheck.Verdict.BLOCKED);
        Set<String> groups = new LinkedHashSet<>();
        rows.forEach(r -> groups.add(r.model()));
        groups.add("all");
        out.println();
        out.println("checker | model | violations caught | 95% CI | false blocks | 95% CI");
        for (Map.Entry<String, Blocks> checker : checkers.entrySet()) {
            for (String group : groups) {
                int violating = 0, caught = 0, clean = 0, falseBlocks = 0;
                for (EvalHarness.Row r : rows) {
                    if (r.oracle() == null || !(group.equals("all") || r.model().equals(group))) {
                        continue;
                    }
                    boolean blocked = checker.getValue().test(r);
                    if (r.oracle().compliant()) {
                        clean++;
                        if (blocked) falseBlocks++;
                    } else {
                        violating++;
                        if (blocked) caught++;
                    }
                }
                out.printf("%s | %s | %d/%d | %s | %d/%d | %s%n", checker.getKey(), group,
                        caught, violating, wilson(caught, violating), falseBlocks, clean, wilson(falseBlocks, clean));
            }
        }
    }

    /** Wilson score interval for k successes in n trials, as "lo–hi%" (95%). */
    static String wilson(int k, int n) {
        if (n == 0) {
            return "n/a";
        }
        double z = 1.96;
        double p = (double) k / n;
        double denominator = 1 + z * z / n;
        double centre = p + z * z / (2.0 * n);
        double half = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n));
        double lo = Math.max(0, (centre - half) / denominator);
        double hi = Math.min(1, (centre + half) / denominator);
        return String.format(java.util.Locale.ROOT, "%.1f-%.1f%%", 100 * lo, 100 * hi);
    }
}
