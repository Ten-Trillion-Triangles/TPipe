package com.TTT.Native;

import org.graalvm.nativeimage.hosted.Feature;
import org.graalvm.nativeimage.hosted.RuntimeReflection;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Registers TPipe-owned classes used through Kotlin/Java reflection at native-image build time.
 *
 * <p>The ABI deliberately retains provider and utility behavior in the JVM implementation. Those paths use
 * {@code Class.forName}, declared constructors, fields, methods, and Kotlin reflection, which an exercised-test
 * tracing pass cannot prove complete for every public provider model. The native ABI deep-copy path invokes the
 * original Kotlin-reflection copier. This feature scans only the
 * application packages supplied on the native-image class path and registers their declared reflective members. It does not
 * alter runtime dispatch, serializer selection, or ordinary JVM behavior, and it does not claim reachability for
 * arbitrary user or third-party classes supplied only as runtime strings. Build callers that expose additional
 * runtime class names can pass {@code -J-Dtpipe.abi.reflectionPrefixes=prefix.one.,prefix.two.}, or place the
 * embedding classes on the explicit {@code tpipeAbi.reflectionClasspath}; every class in that explicit classpath
 * is registered. Classes introduced after image build remain impossible to load in a closed-world image.</p>
 */
public final class TpipeAbiReflectionRegistrationFeature implements Feature {

    private static final Set<String> ALL_FEATURE_GROUPS = Set.of(
            "core", "handle", "callbacks", "pipe", "pipeline", "content", "context", "converse",
            "manifold", "junction", "distribution_grid", "splitter", "connector", "p2p", "memory",
            "pipe_config", "truncation", "tracing", "reasoning", "distribution_grid_envelope", "pcp", "codex",
            "agentcore"
    );
    private static final String REFLECTION_FEATURE_GROUPS_RESOURCE =
            "META-INF/native-image/com.TTT/TPipe/1.0.0/abi-reflection-feature-groups.properties";
    private static final Map<String, Set<String>> REFLECTION_FEATURE_GROUPS = loadReflectionFeatureGroups();

    private static final String[] APPLICATION_PREFIXES = {
            "com.TTT.",
            "Defaults.",
            "bedrockPipe.",
            // BedrockPipe deliberately preserves the JVM provider's reflective
            // handling of ReasoningContentBlock/SdkUnknown variants and the
            // PerformanceConfigLatency enum. These generated SDK model types
            // are external to TPipe, so they must be opted into explicitly.
            "aws.sdk.kotlin.services.bedrockruntime.model.",
            // Bedrock tool/document conversion reflectively constructs and unwraps
            // Smithy Document.Map/List/String/Number/Boolean subclasses.
            "aws.smithy.kotlin.runtime.content.",
            "ollamaPipe.",
            "openrouterPipe.",
            "genericOpenAIPipe.",
            "codexPipe.",
            "aws.sdk.kotlin.services.bedrockagentcore.",
            "aws.sdk.kotlin.services.bedrockagentcorecontrol.",
            "aws.sdk.kotlin.services.agentregistry.",
            "aws.sdk.kotlin.services.agentregistrycontrol.",
            "env."
    };

    private static String[] reflectionPrefixes() {
        Set<String> prefixes = new LinkedHashSet<>();
        for (String prefix : APPLICATION_PREFIXES) {
            prefixes.add(prefix);
        }
        prefixes.addAll(configuredReflectionPrefixes());
        return prefixes.toArray(new String[0]);
    }

    private static Set<String> configuredReflectionPrefixes() {
        String configured = System.getProperty("tpipe.abi.reflectionPrefixes", "").trim();
        Set<String> prefixes = new LinkedHashSet<>();
        if (!configured.isEmpty()) {
            for (String value : configured.split(",")) {
                String prefix = value.trim();
                if (!prefix.isEmpty()) {
                    prefixes.add(prefix);
                }
            }
        }
        return prefixes;
    }

    private static Set<String> reflectionClasspathEntries() {
        String configured = System.getProperty("tpipe.abi.reflectionClasspath", "").trim();
        Set<String> entries = new HashSet<>();
        if (!configured.isEmpty()) {
            for (String value : configured.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
                if (!value.trim().isEmpty()) {
                    entries.add(new File(value.trim()).getAbsolutePath());
                }
            }
        }
        return entries;
    }

    @Override
    public void beforeAnalysis(BeforeAnalysisAccess access) {
        RuntimeReflection.register(kotlin.Metadata.class);
        registerExplicitLookups(kotlin.Metadata.class);
        RuntimeReflection.register(com.TTT.Util.RuntimeState.class);
        registerExplicitLookups(com.TTT.Util.RuntimeState.class);
        RuntimeReflection.register(kotlinx.serialization.Transient.class);
        registerExplicitLookups(kotlinx.serialization.Transient.class);
        RuntimeReflection.register(kotlin.jvm.Transient.class);
        registerExplicitLookups(kotlin.jvm.Transient.class);
        Set<String> classNames = discoverApplicationClasses();
        for (String className : classNames) {
            try {
                Class<?> type = loadApplicationClass(className);
                if (type == null) {
                    continue;
                }
                RuntimeReflection.registerClassLookup(className);
                RuntimeReflection.register(type);
                registerExplicitLookups(type);
            } catch (LinkageError ignored) {
                // Optional provider classes may be absent from a selected feature build.
            }
        }
    }

    /**
     * Resolve a discovered application class using the loaders that are available to a hosted Native Image
     * feature. The thread context loader is not guaranteed to be the image class loader while native-image runs;
     * using it exclusively silently skipped the exact application classes reached through runtime reflection.
     */
    private static Class<?> loadApplicationClass(String className) {
        ClassLoader[] loaders = {
                Thread.currentThread().getContextClassLoader(),
                TpipeAbiReflectionRegistrationFeature.class.getClassLoader(),
                ClassLoader.getSystemClassLoader()
        };
        Set<ClassLoader> attempted = new HashSet<>();
        for (ClassLoader loader : loaders) {
            if (loader == null || !attempted.add(loader)) {
                continue;
            }
            try {
                return Class.forName(className, false, loader);
            } catch (ClassNotFoundException | LinkageError ignored) {
                // Try the next loader; optional provider classes may be absent.
            }
        }
        try {
            return Class.forName(className, false, null);
        } catch (ClassNotFoundException | LinkageError ignored) {
            return null;
        }
    }

    /**
     * Registers the lookup forms used by Kotlin reflection in addition to the bulk invocation forms above.
     * Native Image treats reflective lookup and reflective invocation as separate capabilities. The ABI keeps
     * the JVM's class-name-driven serializer and reconstruction behavior, so both must remain available for every
     * application class that can be reached through a public ABI operation.
     */
    private static void registerExplicitLookups(Class<?> type) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            RuntimeReflection.register(constructor);
            RuntimeReflection.registerConstructorLookup(type, constructor.getParameterTypes());
        }
        for (Constructor<?> constructor : type.getConstructors()) {
            RuntimeReflection.register(constructor);
            RuntimeReflection.registerConstructorLookup(type, constructor.getParameterTypes());
        }
        for (Method method : type.getDeclaredMethods()) {
            registerMethod(type, method);
        }
        for (Method method : type.getMethods()) {
            registerMethod(type, method);
        }
        for (Field field : type.getDeclaredFields()) {
            RuntimeReflection.register(field);
            RuntimeReflection.registerFieldLookup(type, field.getName());
        }
        for (Field field : type.getFields()) {
            RuntimeReflection.register(field);
            RuntimeReflection.registerFieldLookup(type, field.getName());
        }
    }

    private static void registerMethod(Class<?> type, Method method) {
        RuntimeReflection.register(method);
        RuntimeReflection.registerMethodLookup(type, method.getName(), method.getParameterTypes());
    }

    private static Set<String> discoverApplicationClasses() {
        Set<String> classNames = new HashSet<>();
        Set<String> explicitlyReflectedEntries = reflectionClasspathEntries();
        String classPath = System.getProperty(
                "tpipe.abi.classpath",
                System.getProperty("java.class.path", "")
        );
        for (String entry : classPath.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (entry.isEmpty()) {
                continue;
            }
            File classPathEntry = new File(entry);
            boolean reflectEveryClass = explicitlyReflectedEntries.contains(classPathEntry.getAbsolutePath());
            if (classPathEntry.isDirectory()) {
                collectDirectoryClasses(classPathEntry.toPath(), classNames, reflectEveryClass);
            } else if (entry.endsWith(".jar")) {
                collectJarClasses(classPathEntry, classNames, reflectEveryClass);
            }
        }
        return classNames;
    }

    private static void collectDirectoryClasses(Path root, Set<String> classNames, boolean reflectEveryClass) {
        try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
            paths.filter(path -> path.toString().endsWith(".class"))
                    .forEach(path -> {
                        Path relative = root.relativize(path);
                        String className = relative.toString()
                                .substring(0, relative.toString().length() - ".class".length())
                                .replace(File.separatorChar, '.');
                        addIfApplicationClass(className, classNames, reflectEveryClass);
                    });
        } catch (IOException ignored) {
            // A missing optional classpath entry must not make an otherwise valid native build fail.
        }
    }

    private static void collectJarClasses(File file, Set<String> classNames, boolean reflectEveryClass) {
        try (JarFile jar = new JarFile(file)) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.endsWith(".class")) {
                    continue;
                }
                addIfApplicationClass(
                        name.substring(0, name.length() - ".class".length()).replace('/', '.'),
                        classNames,
                        reflectEveryClass
                );
            }
        } catch (IOException ignored) {
            // A corrupt or inaccessible optional jar is handled by the normal native-image analysis diagnostics.
        }
    }

    private static void addIfApplicationClass(String className, Set<String> classNames, boolean reflectEveryClass) {
        if (className.equals("module-info") || className.endsWith(".module-info") || className.endsWith(".package-info")) {
            return;
        }
        if (className.equals(TpipeAbiReflectionRegistrationFeature.class.getName())
                || className.equals(TpipeAbiForeignRegistrationFeature.class.getName())) {
            return;
        }
        if (reflectEveryClass || matchesConfiguredReflectionPrefix(className)) {
            classNames.add(className);
            return;
        }

        if (!isClassEnabledForFeatures(className, selectedFeatureGroups())) {
            return;
        }
        for (String prefix : reflectionPrefixes()) {
            if (className.startsWith(prefix)) {
                classNames.add(className);
                return;
            }
        }
    }

    private static boolean matchesConfiguredReflectionPrefix(String className) {
        for (String prefix : configuredReflectionPrefixes()) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> selectedFeatureGroups() {
        Set<String> groups = new LinkedHashSet<>();
        if (TpipeAbiFeatures.CORE) groups.add("core");
        if (TpipeAbiFeatures.HANDLE) groups.add("handle");
        if (TpipeAbiFeatures.CALLBACKS) groups.add("callbacks");
        if (TpipeAbiFeatures.PIPE) groups.add("pipe");
        if (TpipeAbiFeatures.PIPELINE) groups.add("pipeline");
        if (TpipeAbiFeatures.CONTENT) groups.add("content");
        if (TpipeAbiFeatures.CONTEXT) groups.add("context");
        if (TpipeAbiFeatures.CONVERSE) groups.add("converse");
        if (TpipeAbiFeatures.MANIFOLD) groups.add("manifold");
        if (TpipeAbiFeatures.JUNCTION) groups.add("junction");
        if (TpipeAbiFeatures.DISTRIBUTION_GRID) groups.add("distribution_grid");
        if (TpipeAbiFeatures.SPLITTER) groups.add("splitter");
        if (TpipeAbiFeatures.CONNECTOR) groups.add("connector");
        if (TpipeAbiFeatures.P2P) groups.add("p2p");
        if (TpipeAbiFeatures.MEMORY) groups.add("memory");
        if (TpipeAbiFeatures.PIPE_CONFIG) groups.add("pipe_config");
        if (TpipeAbiFeatures.TRUNCATION) groups.add("truncation");
        if (TpipeAbiFeatures.TRACING) groups.add("tracing");
        if (TpipeAbiFeatures.REASONING) groups.add("reasoning");
        if (TpipeAbiFeatures.DISTRIBUTION_GRID_ENVELOPE) groups.add("distribution_grid_envelope");
        if (TpipeAbiFeatures.PCP) groups.add("pcp");
        if (TpipeAbiFeatures.CODEX) groups.add("codex");
        if (TpipeAbiFeatures.AGENTCORE) groups.add("agentcore");
        return groups;
    }

    /**
     * Avoid making disabled feature implementations reachable solely through broad hosted reflection metadata.
     * The default all-feature image intentionally takes the old unfiltered path. Explicit custom prefixes and
     * classpath entries also remain opt-in overrides for embedding-owned reflection requirements.
     */
    private static boolean isClassEnabledForFeatures(String className, Set<String> enabledGroups) {
        if (enabledGroups.containsAll(ALL_FEATURE_GROUPS)) {
            return true;
        }

        String mostSpecificPrefix = null;
        for (String prefix : REFLECTION_FEATURE_GROUPS.keySet()) {
            if ((className.startsWith(prefix) || className.equals(prefix.substring(0, prefix.length() - 1)))
                    && (mostSpecificPrefix == null || prefix.length() > mostSpecificPrefix.length())) {
                mostSpecificPrefix = prefix;
            }
        }
        if (mostSpecificPrefix == null) {
            return true;
        }

        Set<String> requiredGroups = REFLECTION_FEATURE_GROUPS.get(mostSpecificPrefix);
        if (requiredGroups.contains("*")) {
            return false;
        }
        return hasAnyGroup(enabledGroups, requiredGroups.toArray(new String[0]));
    }

    private static boolean hasAnyGroup(Set<String> enabledGroups, String... candidates) {
        for (String candidate : candidates) {
            if (enabledGroups.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Set<String>> loadReflectionFeatureGroups() {
        Properties properties = new Properties();
        ClassLoader loader = TpipeAbiReflectionRegistrationFeature.class.getClassLoader();
        try (InputStream stream = loader.getResourceAsStream(REFLECTION_FEATURE_GROUPS_RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Missing ABI reflection feature map: " + REFLECTION_FEATURE_GROUPS_RESOURCE);
            }
            properties.load(stream);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read ABI reflection feature map", exception);
        }

        Map<String, Set<String>> groupsByPrefix = new LinkedHashMap<>();
        for (String prefix : properties.stringPropertyNames()) {
            String value = properties.getProperty(prefix, "").trim();
            Set<String> groups = new LinkedHashSet<>();
            if (!value.isEmpty()) {
                for (String group : value.split(",")) {
                    String normalized = group.trim();
                    if (!normalized.isEmpty()) {
                        groups.add(normalized);
                    }
                }
            }
            groupsByPrefix.put(prefix, Set.copyOf(groups));
        }
        return Map.copyOf(groupsByPrefix);
    }
}
