package abi.fixture.test;

import com.TTT.Native.TpipeAbiReflectionRegistrationFeature;
import com.TTT.Native.TpipeAbiFeatures;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TpipeAbiReflectionRegistrationFeatureTest {

    @Test
    void partialFeatureSelectionDoesNotRootDisabledProviderImplementations() throws Exception {
        Set<String> coreContextMemory = Set.of("core", "handle", "callbacks", "context", "memory");

        assertFalse(isClassEnabled("bedrockPipe.BedrockPipe", coreContextMemory));
        assertFalse(isClassEnabled("aws.sdk.kotlin.services.bedrockruntime.model.ConverseRequest", coreContextMemory));
        assertFalse(isClassEnabled("Defaults.DefaultsManifoldDsl", coreContextMemory));
        assertFalse(isClassEnabled("com.TTT.Native.NativeBridge", coreContextMemory));
        assertFalse(isClassEnabled("com.TTT.Native.TPipeBootstrap", coreContextMemory));
        assertFalse(isClassEnabled("com.TTT.Pipeline.Pipeline", coreContextMemory));
        assertFalse(isClassEnabled("com.TTT.Pipeline", coreContextMemory));
        assertFalse(isClassEnabled("com.TTT.P2P.P2PTransport", coreContextMemory));
        assertFalse(isClassEnabled("com.TTT.TraceServer.TraceServer", coreContextMemory));
        assertFalse(isClassEnabled("io.ktor.websocket.WebSocketSession", coreContextMemory));
        assertTrue(isClassEnabled("com.TTT.Context.ContextWindow", coreContextMemory));

        Set<String> manifoldWithProviders = new LinkedHashSet<>(coreContextMemory);
        manifoldWithProviders.add("manifold");
        assertTrue(isClassEnabled("bedrockPipe.BedrockPipe", manifoldWithProviders));
        assertTrue(isClassEnabled("Defaults.DefaultsManifoldDsl", manifoldWithProviders));
        Set<String> pipelineEnabled = new LinkedHashSet<>(coreContextMemory);
        pipelineEnabled.add("pipeline");
        assertTrue(isClassEnabled("com.TTT.Pipeline", pipelineEnabled));
        Set<String> tracingEnabled = new LinkedHashSet<>(coreContextMemory);
        tracingEnabled.add("tracing");
        assertTrue(isClassEnabled("io.ktor.websocket.WebSocketSession", tracingEnabled));
    }

    @Test
    void codexReflectionFollowsTheIndependentlySelectableCodexFeature() throws Exception {
        Set<String> coreContextMemory = Set.of("core", "handle", "callbacks", "context", "memory");
        assertFalse(isClassEnabled("codexPipe.CodexAccessProfile", coreContextMemory));
        assertFalse(isClassEnabled("genericOpenAIPipe.GenericOpenAIPipe", coreContextMemory));

        Set<String> codexEnabled = new LinkedHashSet<>(coreContextMemory);
        codexEnabled.add("codex");
        assertTrue(isClassEnabled("codexPipe.CodexAccessProfile", codexEnabled));
        assertTrue(isClassEnabled("genericOpenAIPipe.GenericOpenAIPipe", codexEnabled));
    }

    @Test
    void agentCoreReflectionFollowsTheIndependentlySelectableAgentCoreFeature() throws Exception {
        Set<String> coreOnly = Set.of("core", "handle", "callbacks");
        assertFalse(isClassEnabled("com.TTT.AgentCore.runtime.AgentCoreRuntimeClient", coreOnly));
        assertFalse(isClassEnabled(
                "aws.sdk.kotlin.services.bedrockagentcore.model.InvokeAgentRuntimeRequest",
                coreOnly
        ));
        assertFalse(isClassEnabled("com.TTT.MCP.Client.McpRemoteClient", coreOnly));

        Set<String> agentCoreEnabled = new LinkedHashSet<>(coreOnly);
        agentCoreEnabled.add("agentcore");
        assertTrue(isClassEnabled("com.TTT.AgentCore.runtime.AgentCoreRuntimeClient", agentCoreEnabled));
        assertTrue(isClassEnabled(
                "aws.sdk.kotlin.services.bedrockagentcore.model.InvokeAgentRuntimeRequest",
                agentCoreEnabled
        ));
        assertTrue(isClassEnabled("com.TTT.MCP.Client.McpRemoteClient", agentCoreEnabled));
    }

    @Test
    void providerAndBridgeReflectionFollowTheSelectedNativeFeatures() throws Exception {
        Set<String> selectedClasses = new LinkedHashSet<>();
        Method addClassMethod = TpipeAbiReflectionRegistrationFeature.class.getDeclaredMethod(
                "addIfApplicationClass",
                String.class,
                Set.class,
                boolean.class
        );
        addClassMethod.setAccessible(true);

        addClassMethod.invoke(null, "bedrockPipe.BedrockPipe", selectedClasses, false);
        addClassMethod.invoke(null, "codexPipe.CodexAccessProfile", selectedClasses, false);
        addClassMethod.invoke(null, "com.TTT.AgentCore.runtime.AgentCoreRuntimeClient", selectedClasses, false);
        addClassMethod.invoke(null, "aws.sdk.kotlin.services.bedrockagentcore.model.InvokeAgentRuntimeRequest", selectedClasses, false);
        addClassMethod.invoke(null, "com.TTT.Native.NativeBridge", selectedClasses, false);
        addClassMethod.invoke(null, "com.TTT.Context.ContextWindow", selectedClasses, false);

        boolean providerFeaturesEnabled = TpipeAbiFeatures.PIPE
                || TpipeAbiFeatures.PIPELINE
                || TpipeAbiFeatures.MANIFOLD
                || TpipeAbiFeatures.DISTRIBUTION_GRID;
        boolean allFeaturesEnabled = TpipeAbiFeatures.PIPE
                && TpipeAbiFeatures.PIPELINE
                && TpipeAbiFeatures.CONTENT
                && TpipeAbiFeatures.CONTEXT
                && TpipeAbiFeatures.CONVERSE
                && TpipeAbiFeatures.MANIFOLD
                && TpipeAbiFeatures.JUNCTION
                && TpipeAbiFeatures.DISTRIBUTION_GRID
                && TpipeAbiFeatures.SPLITTER
                && TpipeAbiFeatures.CONNECTOR
                && TpipeAbiFeatures.P2P
                && TpipeAbiFeatures.MEMORY
                && TpipeAbiFeatures.PIPE_CONFIG
                && TpipeAbiFeatures.TRUNCATION
                && TpipeAbiFeatures.TRACING
                && TpipeAbiFeatures.REASONING
                && TpipeAbiFeatures.DISTRIBUTION_GRID_ENVELOPE
                && TpipeAbiFeatures.PCP
                && TpipeAbiFeatures.CODEX
                && TpipeAbiFeatures.AGENTCORE;
        boolean codexEnabled = TpipeAbiFeatures.CODEX;
        boolean agentCoreEnabled = TpipeAbiFeatures.AGENTCORE;

        assertEquals(providerFeaturesEnabled, selectedClasses.contains("bedrockPipe.BedrockPipe"),
                "provider reflection must be registered only when an ABI group can invoke provider implementations");
        assertEquals(allFeaturesEnabled, selectedClasses.contains("com.TTT.Native.NativeBridge"),
                "the monolithic bridge must not root disabled entrypoint implementations in a partial image");
        assertTrue(selectedClasses.contains("com.TTT.Context.ContextWindow"),
                "a selected context class must remain available to reflection");
        assertEquals(codexEnabled, selectedClasses.contains("codexPipe.CodexAccessProfile"),
                "Codex reflection must follow the independently selectable Codex feature group");
        assertEquals(agentCoreEnabled, selectedClasses.contains("com.TTT.AgentCore.runtime.AgentCoreRuntimeClient"),
                "AgentCore reflection must follow the independently selectable AgentCore feature group");
        assertEquals(agentCoreEnabled, selectedClasses.contains("aws.sdk.kotlin.services.bedrockagentcore.model.InvokeAgentRuntimeRequest"),
                "AgentCore SDK-model reflection must follow the independently selectable AgentCore feature group");
        if (!allFeaturesEnabled) {
            assertFalse(selectedClasses.contains("bedrockPipe.BedrockPipe"),
                    "the minimal core/context/memory image must not root provider implementation methods");
        }
    }

    @Test
    void blankConfiguredPrefixesDoNotMatchEveryClass() throws Exception {
        String propertyName = "tpipe.abi.reflectionPrefixes";
        String previousValue = System.getProperty(propertyName);
        try {
            System.setProperty(propertyName, "abi.embedding., ,org.example.,abi.embedding.");

            Method prefixMethod = TpipeAbiReflectionRegistrationFeature.class.getDeclaredMethod("reflectionPrefixes");
            prefixMethod.setAccessible(true);
            String[] prefixes = (String[]) prefixMethod.invoke(null);
            List<String> prefixList = Arrays.asList(prefixes);

            assertEquals(List.of(
                    "com.TTT.",
                    "Defaults.",
                    "bedrockPipe.",
                    "aws.sdk.kotlin.services.bedrockruntime.model.",
                    "aws.smithy.kotlin.runtime.content.",
                    "ollamaPipe.",
                    "openrouterPipe.",
                    "genericOpenAIPipe.",
                    "codexPipe.",
                    "aws.sdk.kotlin.services.bedrockagentcore.",
                    "aws.sdk.kotlin.services.bedrockagentcorecontrol.",
                    "aws.sdk.kotlin.services.agentregistry.",
                    "aws.sdk.kotlin.services.agentregistrycontrol.",
                    "env.",
                    "abi.embedding.",
                    "org.example."
            ), prefixList);
        } finally {
            if (previousValue == null) {
                System.clearProperty(propertyName);
            } else {
                System.setProperty(propertyName, previousValue);
            }
        }
    }

    private static boolean isClassEnabled(String className, Set<String> selectedGroups) throws Exception {
        Method selector = TpipeAbiReflectionRegistrationFeature.class.getDeclaredMethod(
                "isClassEnabledForFeatures",
                String.class,
                Set.class
        );
        selector.setAccessible(true);
        return (boolean) selector.invoke(null, className, selectedGroups);
    }
}
