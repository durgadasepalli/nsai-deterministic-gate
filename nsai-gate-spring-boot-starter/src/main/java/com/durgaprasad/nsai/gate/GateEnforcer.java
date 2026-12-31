package com.durgaprasad.nsai.gate;

import com.durgaprasad.nsai.core.RepairChange;
import com.durgaprasad.nsai.core.RepairConsistency;
import com.durgaprasad.nsai.core.RepairResult;
import com.durgaprasad.nsai.core.SymbolicConnector;
import com.durgaprasad.nsai.core.ValidationResult;
import com.durgaprasad.nsai.core.Violation;
import com.durgaprasad.nsai.gate.config.EnforcementConfig;
import com.durgaprasad.nsai.gate.config.EnforcementMode;
import com.durgaprasad.nsai.gate.exception.ComplianceViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The gate's decision, shared by every entry point (the {@code @NSDeterministicGate} aspect and the
 * Spring AI advisor), so they cannot disagree.
 * <p>
 * Given model output for an intent, it returns the output unchanged when every rule passes, returns
 * a deterministically repaired copy in {@code SOFT_REPAIR} mode when the rule source can repair it
 * and the repair passes every rule, and otherwise throws {@link ComplianceViolationException}.
 * With strict repair (the default, {@code nsai.gateway.enforcement.strict-repair}), a repair is also
 * rejected when the original value still appears elsewhere in the answer, for example in a message.
 * An unknown rule source fails with {@link IllegalStateException}: a misconfiguration never
 * switches the gate off. Every decision is written as one audit log line.
 */
public final class GateEnforcer {

    // Same logger name as before 1.7.0, so existing log filters and alerts on the audit lines keep working.
    private static final Logger log =
            LoggerFactory.getLogger("com.durgaprasad.nsai.gate.aspect.DeterministicGateAspect");

    /** Rule ID reported when strict repair rejects a repair that left the original value in the answer. */
    public static final String STALE_REPAIR_RULE_ID = "repair-consistency";

    private final List<SymbolicConnector> connectors;
    private final EnforcementConfig enforcementConfig;

    public GateEnforcer(List<SymbolicConnector> connectors, EnforcementConfig enforcementConfig) {
        this.connectors = connectors == null ? List.of() : connectors;
        this.enforcementConfig = Objects.requireNonNull(enforcementConfig, "enforcementConfig");
    }

    /**
     * Checks {@code proposal} against the rules of {@code intent} in the rule source {@code sourceId}.
     *
     * @param intent       the business intent whose rules apply
     * @param sourceId     the rule source, e.g. {@code LOCAL_RULES} or {@code NEO4J_RULES}
     * @param proposal     the model output to check
     * @param allowRepair  whether {@code SOFT_REPAIR} may repair this output
     * @param origin       where the call came from, passed to the connector as {@code origin}
     * @return the original proposal, or a repaired copy that passes every rule
     * @throws ComplianceViolationException when the proposal is rejected
     * @throws IllegalStateException        when no rule source is registered as {@code sourceId}
     */
    public String enforce(String intent, String sourceId, String proposal, boolean allowRepair, String origin) {
        SymbolicConnector connector = connectors.stream()
                .filter(c -> c.getSourceIdentifier().equals(sourceId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No SymbolicConnector registered for symbolicSource '" + sourceId
                                + "' (intent " + intent + "). Registered sources: "
                                + connectors.stream().map(SymbolicConnector::getSourceIdentifier).toList()));

        Map<String, Object> context = new HashMap<>();
        context.put("origin", origin);

        ValidationResult result = connector.evaluate(intent, proposal, context);
        String source = connector.getSourceIdentifier();

        if (result.valid()) {
            log.info("[NSAI-Gate] intent={} source={} verdict=ALLOWED", intent, source);
            return proposal;
        }

        String reasons = result.violations().stream()
                .map(Violation::toString)
                .collect(Collectors.joining("; "));
        // The raw proposal may contain personal data, so it is logged only at DEBUG.
        log.debug("[NSAI-Gate] Rejected proposal for intent={}: {}", intent, proposal);

        if (enforcementConfig.getMode() == EnforcementMode.HARD_REJECT) {
            log.info("[NSAI-Gate] intent={} source={} verdict=BLOCKED mode=HARD_REJECT violations=[{}]",
                    intent, source, reasons);
            throw new ComplianceViolationException(
                    "Execution halted: Neural payload violated strict deterministic constraints for intent: "
                            + intent + " [" + reasons + "]",
                    intent, result.violations());
        }

        // SOFT_REPAIR: let the rule source repair the proposal deterministically, if allowed.
        if (allowRepair) {
            Optional<RepairResult> repair = connector.repair(intent, proposal, result, context);
            if (repair.isPresent()) {
                String changes = repair.get().changes().stream()
                        .map(RepairChange::toString)
                        .collect(Collectors.joining("; "));
                List<String> stale = enforcementConfig.isStrictRepair()
                        ? RepairConsistency.staleValues(repair.get().repairedProposal(), repair.get().changes())
                        : List.of();
                if (stale.isEmpty()) {
                    log.info("[NSAI-Gate] intent={} source={} verdict=REPAIRED mode=SOFT_REPAIR changes=[{}]",
                            intent, source, changes);
                    return repair.get().repairedProposal();
                }
                // Strict repair: the repaired answer would contradict itself, so reject it.
                String staleText = String.join("; ", stale);
                log.info("[NSAI-Gate] intent={} source={} verdict=BLOCKED mode=SOFT_REPAIR reason=stale-repair"
                        + " violations=[{}] stale=[{}]", intent, source, reasons, staleText);
                List<Violation> violations = new ArrayList<>(result.violations());
                violations.add(new Violation(STALE_REPAIR_RULE_ID, staleText));
                throw new ComplianceViolationException(
                        "Neural payload violated deterministic constraints for intent " + intent
                                + " and could not be repaired consistently [" + reasons + "; " + staleText + "]",
                        intent, violations);
            }
        }

        // Not repairable: reject, exactly as in HARD_REJECT.
        log.info("[NSAI-Gate] intent={} source={} verdict=BLOCKED mode=SOFT_REPAIR reason=not-repairable violations=[{}]",
                intent, source, reasons);
        throw new ComplianceViolationException(
                "Neural payload violated deterministic constraints for intent " + intent
                        + " and could not be repaired [" + reasons + "]",
                intent, result.violations());
    }
}
