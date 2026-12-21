package com.durgaprasad.nsai.springai;

import com.durgaprasad.nsai.core.SymbolicConnector;
import com.durgaprasad.nsai.gate.GateEnforcer;
import com.durgaprasad.nsai.gate.config.EnforcementConfig;
import com.durgaprasad.nsai.gate.config.NsaiGateAutoConfiguration;
import com.durgaprasad.nsai.graph.GraphRulesConfiguration;
import com.durgaprasad.nsai.local.LocalModeConfiguration;
import org.springframework.ai.chat.client.ChatClientCustomizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers {@link NsaiGateAdvisor} when Spring AI's {@code ChatClient} is on the classpath.
 * <p>
 * Settings ({@code nsai.gateway.spring-ai.*}): {@code enabled} (default {@code true}),
 * {@code default-intent}, {@code source} (default {@code LOCAL_RULES}), {@code allow-repair}
 * (default {@code true}) and {@code register-default} (default {@code false}; when {@code true}
 * the advisor is added to every {@code ChatClient} built from Spring AI's auto-configured builder).
 * The enforcement mode is the gate's own {@code nsai.gateway.enforcement.mode}.
 */
@AutoConfiguration(after = {NsaiGateAutoConfiguration.class, LocalModeConfiguration.class,
        GraphRulesConfiguration.class})
@ConditionalOnClass(name = "org.springframework.ai.chat.client.ChatClient")
@ConditionalOnProperty(prefix = "nsai.gateway.spring-ai", name = "enabled", havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties({NsaiSpringAiProperties.class, EnforcementConfig.class})
public class NsaiSpringAiAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public NsaiGateAdvisor nsaiGateAdvisor(ObjectProvider<SymbolicConnector> connectors,
                                           EnforcementConfig enforcementConfig,
                                           NsaiSpringAiProperties properties) {
        GateEnforcer enforcer = new GateEnforcer(connectors.orderedStream().toList(), enforcementConfig);
        return new NsaiGateAdvisor(enforcer, properties.getDefaultIntent(), properties.getSource(),
                properties.isAllowRepair());
    }

    @Bean
    @ConditionalOnProperty(prefix = "nsai.gateway.spring-ai", name = "register-default", havingValue = "true")
    public ChatClientCustomizer nsaiGateChatClientCustomizer(NsaiGateAdvisor nsaiGateAdvisor) {
        return builder -> builder.defaultAdvisors(nsaiGateAdvisor);
    }
}
