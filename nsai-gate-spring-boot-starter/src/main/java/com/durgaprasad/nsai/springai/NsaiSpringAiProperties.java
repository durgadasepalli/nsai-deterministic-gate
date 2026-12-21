package com.durgaprasad.nsai.springai;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Spring AI settings ({@code nsai.gateway.spring-ai.*}). Used only when Spring AI is on the classpath.
 */
@ConfigurationProperties(prefix = "nsai.gateway.spring-ai")
public class NsaiSpringAiProperties {

    /** Create the {@link NsaiGateAdvisor} bean. */
    private boolean enabled = true;

    /** Intent used when a call sets no {@code NsaiGateAdvisor.INTENT} parameter. Empty: every call must set one. */
    private String defaultIntent;

    /** Rule source to check answers against: {@code LOCAL_RULES}, {@code NEO4J_RULES} or your own. */
    private String source = "LOCAL_RULES";

    /** Whether {@code SOFT_REPAIR} may repair an answer (as {@code allowRepair} on the annotation). */
    private boolean allowRepair = true;

    /**
     * Add the advisor to every {@code ChatClient} built from Spring AI's auto-configured
     * {@code ChatClient.Builder}. Off by default: you choose which clients are gated.
     */
    private boolean registerDefault = false;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDefaultIntent() {
        return defaultIntent;
    }

    public void setDefaultIntent(String defaultIntent) {
        this.defaultIntent = defaultIntent;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public boolean isAllowRepair() {
        return allowRepair;
    }

    public void setAllowRepair(boolean allowRepair) {
        this.allowRepair = allowRepair;
    }

    public boolean isRegisterDefault() {
        return registerDefault;
    }

    public void setRegisterDefault(boolean registerDefault) {
        this.registerDefault = registerDefault;
    }
}
