package com.durgaprasad.nsai.eval;

import com.durgaprasad.nsai.core.RepairChange;
import com.durgaprasad.nsai.core.RepairConsistency;
import com.durgaprasad.nsai.core.RepairResult;
import com.durgaprasad.nsai.core.ValidationResult;
import com.durgaprasad.nsai.core.Violation;
import com.durgaprasad.nsai.local.LocalRuleConnector;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Applies the gate's decision to one model answer in both enforcement modes, using the
 * same connector the Spring aspect calls. HARD_REJECT: allowed or blocked. SOFT_REPAIR:
 * allowed, repaired (clamped and re-checked against every rule) or blocked. Strict soft mode
 * (the default since 1.8.0) also blocks a repair when the original value is still in the answer.
 */
final class GateCheck {

    enum Verdict { ALLOWED, REPAIRED, BLOCKED }

    record Outcome(Verdict hard, Verdict soft, List<String> ruleIds, List<String> changes, String softOutput,
                   Verdict softStrict, List<String> stale) { }

    private final LocalRuleConnector connector;
    private final String intent;

    GateCheck(LocalRuleConnector connector, String intent) {
        this.connector = connector;
        this.intent = intent;
    }

    Outcome check(String output) {
        ValidationResult result = connector.evaluate(intent, output, Map.of());
        if (result.valid()) {
            return new Outcome(Verdict.ALLOWED, Verdict.ALLOWED, List.of(), List.of(), output,
                    Verdict.ALLOWED, List.of());
        }
        List<String> ruleIds = result.violations().stream().map(Violation::ruleId).distinct().toList();
        Optional<RepairResult> repair = connector.repair(intent, output, result, Map.of());
        if (repair.isPresent()) {
            List<String> changes = repair.get().changes().stream().map(GateCheck::describe).toList();
            List<String> stale = RepairConsistency.staleValues(repair.get().repairedProposal(), repair.get().changes());
            return new Outcome(Verdict.BLOCKED, Verdict.REPAIRED, ruleIds, changes, repair.get().repairedProposal(),
                    stale.isEmpty() ? Verdict.REPAIRED : Verdict.BLOCKED, stale);
        }
        return new Outcome(Verdict.BLOCKED, Verdict.BLOCKED, ruleIds, List.of(), null, Verdict.BLOCKED, List.of());
    }

    private static String describe(RepairChange c) {
        return c.field() + ":" + c.from() + "->" + c.to();
    }
}
