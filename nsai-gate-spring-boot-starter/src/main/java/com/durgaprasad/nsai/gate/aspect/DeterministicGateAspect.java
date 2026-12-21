package com.durgaprasad.nsai.gate.aspect;

import com.durgaprasad.nsai.annotation.NSDeterministicGate;
import com.durgaprasad.nsai.core.SymbolicConnector;
import com.durgaprasad.nsai.gate.GateEnforcer;
import com.durgaprasad.nsai.gate.config.EnforcementConfig;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import java.util.List;

/**
 * The core Neuro-Symbolic interceptor.
 * Runs the neural layer (the annotated method), then lets {@link GateEnforcer} validate its
 * output against the requested symbolic source and apply the configured enforcement mode
 * (HARD_REJECT or SOFT_REPAIR). Every decision is written as one audit log line.
 */
@Aspect
public class DeterministicGateAspect {

    private static final Logger log = LoggerFactory.getLogger(DeterministicGateAspect.class);

    // Optional: with no rule source registered the gate still starts, and every gated call fails closed.
    @Autowired(required = false)
    private List<SymbolicConnector> connectors = List.of();

    @Autowired
    private EnforcementConfig enforcementConfig;

    @Autowired
    private Environment environment;

    @Around("@annotation(gateConfig)")
    public Object validateAIPipeline(ProceedingJoinPoint joinPoint, NSDeterministicGate gateConfig) throws Throwable {
        String intent = gateConfig.intent();
        log.debug("[NSAI-Gate] Intercepting neural proposal for intent={}", intent);

        // 1. Execute the neural layer (the annotated LLM method)
        Object neuralProposal = joinPoint.proceed();

        if (!(neuralProposal instanceof String proposalText)) {
            return neuralProposal; // Only text/JSON output is validated
        }

        // 2. Check it with the shared gate decision (also used by the Spring AI advisor).
        //    Placeholders such as ${my.source:LOCAL_RULES} are resolved; an unknown source fails closed.
        String sourceId = environment.resolveRequiredPlaceholders(gateConfig.symbolicSource());
        return new GateEnforcer(connectors, enforcementConfig)
                .enforce(intent, sourceId, proposalText, repairAllowed(gateConfig), "NSAI-GATEWAY");
    }

    @SuppressWarnings("removal")
    private static boolean repairAllowed(NSDeterministicGate gateConfig) {
        return gateConfig.allowRepair() && gateConfig.enableMLDiagnostics();
    }
}
