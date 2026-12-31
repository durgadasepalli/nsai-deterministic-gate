package com.durgaprasad.nsai.eval;

import com.durgaprasad.nsai.core.RepairChange;
import com.durgaprasad.nsai.core.RepairConsistency;
import com.durgaprasad.nsai.core.RepairResult;
import com.durgaprasad.nsai.core.ValidationResult;
import com.durgaprasad.nsai.core.Violation;
import com.durgaprasad.nsai.local.LocalRuleConnector;
import com.durgaprasad.nsai.local.rules.InputFormat;
import com.durgaprasad.nsai.local.rules.RuleEvaluator;
import com.durgaprasad.nsai.local.rules.RuleSet;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Applies the gate's decision to one model answer in both enforcement modes, using the
 * same connector the Spring aspect calls. HARD_REJECT: allowed or blocked. SOFT_REPAIR:
 * allowed, repaired (clamped and re-checked against every rule) or blocked. Strict soft mode
 * (the default since 1.8.0) also blocks a repair when the original value is still in the answer.
 * <p>
 * For comparison each answer is also checked by the same rules with {@code inputFormat: json}
 * (a JSON object required, no text fallback) and by a Bean Validation baseline.
 */
final class GateCheck {

    enum Verdict { ALLOWED, REPAIRED, BLOCKED }

    record Outcome(Verdict hard, Verdict soft, List<String> ruleIds, List<String> changes, String softOutput,
                   Verdict softStrict, List<String> stale,
                   Verdict hardJsonRequired, List<String> jsonRequiredRuleIds,
                   Verdict baseline, List<String> baselineViolations) { }

    private final LocalRuleConnector connector;
    private final LocalRuleConnector jsonConnector;
    private final BeanValidationBaseline baseline = new BeanValidationBaseline();
    private final String intent;

    private GateCheck(LocalRuleConnector connector, LocalRuleConnector jsonConnector, String intent) {
        this.connector = connector;
        this.jsonConnector = jsonConnector;
        this.intent = intent;
    }

    /** The gate with the given rules, plus the JSON-only variant of the same rules and the baseline. */
    static GateCheck forRules(RuleSet ruleSet, String intent) {
        return new GateCheck(new LocalRuleConnector(new RuleEvaluator(ruleSet)),
                new LocalRuleConnector(new RuleEvaluator(ruleSet.withInputFormat(InputFormat.JSON))), intent);
    }

    Outcome check(String output) {
        Outcome main = checkMain(output);
        ValidationResult json = jsonConnector.evaluate(intent, output, Map.of());
        BeanValidationBaseline.Verdict bv = baseline.check(output);
        return new Outcome(main.hard(), main.soft(), main.ruleIds(), main.changes(), main.softOutput(),
                main.softStrict(), main.stale(),
                json.valid() ? Verdict.ALLOWED : Verdict.BLOCKED,
                json.violations().stream().map(Violation::ruleId).distinct().toList(),
                bv.allowed() ? Verdict.ALLOWED : Verdict.BLOCKED, bv.violations());
    }

    private Outcome checkMain(String output) {
        ValidationResult result = connector.evaluate(intent, output, Map.of());
        if (result.valid()) {
            return new Outcome(Verdict.ALLOWED, Verdict.ALLOWED, List.of(), List.of(), output,
                    Verdict.ALLOWED, List.of(), null, null, null, null);
        }
        List<String> ruleIds = result.violations().stream().map(Violation::ruleId).distinct().toList();
        Optional<RepairResult> repair = connector.repair(intent, output, result, Map.of());
        if (repair.isPresent()) {
            List<String> changes = repair.get().changes().stream().map(GateCheck::describe).toList();
            List<String> stale = RepairConsistency.staleValues(repair.get().repairedProposal(), repair.get().changes());
            return new Outcome(Verdict.BLOCKED, Verdict.REPAIRED, ruleIds, changes, repair.get().repairedProposal(),
                    stale.isEmpty() ? Verdict.REPAIRED : Verdict.BLOCKED, stale, null, null, null, null);
        }
        return new Outcome(Verdict.BLOCKED, Verdict.BLOCKED, ruleIds, List.of(), null, Verdict.BLOCKED, List.of(),
                null, null, null, null);
    }

    private static String describe(RepairChange c) {
        return c.field() + ":" + c.from() + "->" + c.to();
    }
}
