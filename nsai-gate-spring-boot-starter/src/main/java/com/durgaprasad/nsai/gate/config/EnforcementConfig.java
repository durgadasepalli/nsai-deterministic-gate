package com.durgaprasad.nsai.gate.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Enforcement settings ({@code nsai.gateway.enforcement.*}).
 */
@ConfigurationProperties(prefix = "nsai.gateway.enforcement")
public class EnforcementConfig {
    
    private EnforcementMode mode = EnforcementMode.SOFT_REPAIR; // Default fallback

    /**
     * Strict repair (default {@code true}): in {@code SOFT_REPAIR} mode, reject a repaired answer when
     * the original value still appears elsewhere in it, such as a message quoting the original rate.
     */
    private boolean strictRepair = true;

    public EnforcementMode getMode() {
        return mode;
    }

    public void setMode(EnforcementMode mode) {
        this.mode = mode;
    }

    public boolean isStrictRepair() {
        return strictRepair;
    }

    public void setStrictRepair(boolean strictRepair) {
        this.strictRepair = strictRepair;
    }
}