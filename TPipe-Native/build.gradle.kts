import org.gradle.api.GradleException
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.compile.JavaCompile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.util.Properties

/** Build-time selection for the TPipe native ABI feature groups. */
open class TpipeAbiExtension {
    /** Explicit allow-list. Null means all groups are enabled before exclusions. */
    var includes: MutableSet<String>? = null

    /** Explicit deny-list applied after the allow-list/default selection. */
    val excludes: MutableSet<String> = linkedSetOf()

    /** Native shared-library base name. */
    var outputBaseName: String = "tpipe-abi"

    /** Optional output directory for the native shared library. */
    var outputDirectory: File? = null

    /** Optional comma-separated package prefixes whose runtime-reflected classes must be retained in native images. */
    var reflectionPrefixes: String = ""

    /** Optional path-separated classpath entries containing embedding-owned reflected classes. */
    var reflectionClasspath: String = ""

    /** Adds feature groups to the explicit allow-list. */
    fun include(vararg groups: String) {
        if (includes == null) includes = linkedSetOf()
        includes!!.addAll(groups)
    }

    /** Adds feature groups to the explicit deny-list. */
    fun exclude(vararg groups: String) {
        excludes.addAll(groups)
    }
}

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.plugin.serialization)
    id("org.graalvm.buildtools.native")
}

group = "com.TTT"
version = "1.0.0"

repositories {
    mavenCentral()
}

val tpipeAbi = extensions.create<TpipeAbiExtension>("tpipeAbi")

/** Resolve the shared-library filename emitted by GraalVM Native Image for the host platform. */
fun tpipeAbiSharedLibraryFileName(
    baseName: String,
    osName: String = System.getProperty("os.name").lowercase(),
): String {
    val normalizedOsName = osName.lowercase()
    return when {
        normalizedOsName.contains("mac") || normalizedOsName.contains("darwin") -> "lib$baseName.dylib"
        normalizedOsName.startsWith("windows") -> "$baseName.dll"
        else -> "lib$baseName.so"
    }
}

/** Resolve the native-image output base name, including the platform prefix convention. */
fun tpipeAbiNativeImageName(
    baseName: String,
    osName: String = System.getProperty("os.name").lowercase(),
): String {
    return if (osName.lowercase().startsWith("windows")) baseName else "lib$baseName"
}

tasks.register("verifyTpipeAbiPlatformNaming") {
    group = "verification"
    description = "Checks shared-library naming for supported operating-system name variants."
    doLast {
        val expected = mapOf(
            "Linux" to ("libtpipe-abi.so" to "libtpipe-abi"),
            "Mac OS X" to ("libtpipe-abi.dylib" to "libtpipe-abi"),
            "Darwin" to ("libtpipe-abi.dylib" to "libtpipe-abi"),
            "Windows 11" to ("tpipe-abi.dll" to "tpipe-abi"),
        )
        for ((osName, names) in expected) {
            check(tpipeAbiSharedLibraryFileName("tpipe-abi", osName.lowercase()) == names.first) {
                "Incorrect shared-library filename for $osName"
            }
            check(tpipeAbiNativeImageName("tpipe-abi", osName.lowercase()) == names.second) {
                "Incorrect native-image base name for $osName"
            }
        }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(24))
    }
}

kotlin {
    jvmToolchain(24)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_24)
    }
}

val rootJarFile = rootProject.tasks.named<Jar>("jar").flatMap { it.archiveFile }
val rootMainKotlinClasses = rootProject.tasks
    .named<KotlinCompile>("compileKotlin")
    .flatMap { it.destinationDirectory }

tasks.withType<KotlinCompile>().configureEach {
    dependsOn(":jar")
    friendPaths.from(rootJarFile, rootMainKotlinClasses)
}

val tpipeAbiFeatureGroups = linkedSetOf(
    "core", "handle", "callbacks", "pipe", "pipeline", "content", "context", "converse",
    "manifold", "junction", "distribution_grid", "splitter", "connector", "p2p", "memory",
    "pipe_config", "truncation", "tracing", "reasoning", "distribution_grid_envelope", "pcp", "codex",
    "agentcore"
)

val tpipeAbiRequiredGroups = setOf("core", "handle", "callbacks")

fun configuredTpipeAbiGroups(): Set<String> {
    val propertyIncludes = providers.gradleProperty("tpipeAbi.include").orNull
        ?.split(',')
        ?.map(String::trim)
        ?.filter(String::isNotEmpty)
        ?.toSet()
    val propertyExcludes = providers.gradleProperty("tpipeAbi.exclude").orNull
        ?.split(',')
        ?.map(String::trim)
        ?.filter(String::isNotEmpty)
        ?.toSet()
        ?: emptySet()
    val includes = tpipeAbi.includes ?: propertyIncludes
    val unknown = ((includes ?: emptySet()) + tpipeAbi.excludes + propertyExcludes) - tpipeAbiFeatureGroups
    if (unknown.isNotEmpty()) {
        throw GradleException("Unknown TPipe ABI feature group(s): ${unknown.sorted().joinToString(", ")}")
    }
    val selected = (includes ?: tpipeAbiFeatureGroups).toMutableSet()
    selected.removeAll(tpipeAbi.excludes)
    selected.removeAll(propertyExcludes)
    val missingRequired = tpipeAbiRequiredGroups - selected
    if (missingRequired.isNotEmpty()) {
        throw GradleException(
            "Required TPipe ABI feature group(s) cannot be excluded: ${missingRequired.sorted().joinToString(", ")}"
        )
    }
    return selected
}

dependencies {
    implementation(project(":"))
    implementation(libs.graalvm.sdk)
    implementation(libs.graalvm.nativeimage)
    implementation(libs.graalvm.word)
    implementation(libs.graalvm.collections)
    implementation(kotlin("reflect"))

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("io.ktor:ktor-client-core:${libs.versions.ktor.version.get()}")
    implementation("io.ktor:ktor-client-cio:${libs.versions.ktor.version.get()}")
    implementation("io.modelcontextprotocol:kotlin-sdk:0.11.1")

    runtimeOnly(project(":TPipe-Bedrock"))
    runtimeOnly(project(":TPipe-Ollama"))
    runtimeOnly(project(":TPipe-OpenRouter"))
    runtimeOnly(project(":TPipe-GenericOpenAI"))
    runtimeOnly(project(":TPipe-Codex"))
    runtimeOnly(project(":TPipe-AgentCore"))
    runtimeOnly(project(":TPipe-MCP"))
    runtimeOnly(project(":TPipe-Defaults"))
    runtimeOnly(project(":TPipe-TraceServer"))
    runtimeOnly(project(":TPipe-Tuner"))

    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testImplementation("org.junit.platform:junit-platform-launcher:1.11.4")
    testImplementation("org.junit.vintage:junit-vintage-engine:5.11.4")
    testImplementation(project(":TPipe-Bedrock"))
    testImplementation(project(":TPipe-Ollama"))
    testImplementation(project(":TPipe-OpenRouter"))
    testImplementation(project(":TPipe-GenericOpenAI"))
    testImplementation(project(":TPipe-Codex"))
    testImplementation(project(":TPipe-AgentCore"))
    testImplementation(project(":TPipe-MCP"))
    testImplementation(project(":TPipe-Defaults"))
    testImplementation(project(":TPipe-TraceServer"))
    testImplementation(project(":TPipe-Tuner"))
}

tasks.test {
    useJUnitPlatform()
    val testHeapSize = (project.findProperty("testHeapSize") as String?) ?: "1g"
    jvmArgs("-Xmx$testHeapSize")
    dependsOn(":TPipe-MCP:classes")
    classpath = classpath.filter { !it.name.endsWith("-all.jar") } +
        files(
            project(":TPipe-MCP").layout.buildDirectory.dir("classes/kotlin/main"),
            project(":TPipe-MCP").layout.buildDirectory.dir("resources/main")
        )
}

val tpipeAbiGeneratedDir = layout.buildDirectory.dir("generated/tpipeAbi")
val tpipeAbiBootstrapGeneratedDir = layout.buildDirectory.dir("generated/tpipeAbiBootstrap")

val generateTpipeAbiBootstrap by tasks.registering {
    group = "tpipeAbi"
    description = "Generates compile-time Kotlin and Java feature constants for the TPipe native ABI."
    inputs.properties(
        mapOf(
            "include" to providers.gradleProperty("tpipeAbi.include").orElse(""),
            "exclude" to providers.gradleProperty("tpipeAbi.exclude").orElse(""),
            "dslInclude" to providers.provider { tpipeAbi.includes?.sorted()?.joinToString(",") ?: "" },
            "dslExclude" to providers.provider { tpipeAbi.excludes.sorted().joinToString(",") }
        )
    )
    inputs.file("src/main/java/com/TTT/Native/TPipeBootstrap.java")
    outputs.dir(tpipeAbiGeneratedDir)
    outputs.dir(tpipeAbiBootstrapGeneratedDir)
    doLast {
        val groups = configuredTpipeAbiGroups()
        val outputRoot = tpipeAbiGeneratedDir.get().asFile
        outputRoot.deleteRecursively()
        val javaPackage = outputRoot.resolve("com/TTT/Native")
        javaPackage.mkdirs()
        val bootstrapSource = file("src/main/java/com/TTT/Native/TPipeBootstrap.java").readText()
        val javaFlags = tpipeAbiFeatureGroups.joinToString("\n") { group ->
            "    public static final boolean ${group.uppercase()} = ${group in groups};"
        }
        val exportedSymbols = Regex("@CEntryPoint\\s*\\(\\s*name\\s*=\\s*\\\"([^\\\"]+)\\\"")
            .findAll(bootstrapSource)
            .map { it.groupValues[1] }
            .filter { it.startsWith("TPipe_") }
            .distinct()
            .toList()
        fun symbolGroup(symbol: String): String = when {
            symbol == "TPipe_init" || symbol == "TPipe_shutdown" ||
                symbol == "TPipe_finalize" ||
                symbol == "TPipe_isInitialized" || symbol == "TPipe_getVersion" ||
                symbol == "TPipe_getCapabilities" || symbol == "TPipe_getLastError" ||
                symbol == "TPipe_errorString" -> "core"
            symbol == "TPipe_RegisterLambda" || symbol == "TPipe_UnregisterLambda" ||
                symbol == "TPipe_ReleaseLambda" ||
                symbol == "TPipe_RegisterLambdaWithResultDeallocator" ||
                symbol.startsWith("TPipe_StreamingCallbackManager_") -> "callbacks"
            symbol.startsWith("TPipe_BedrockGridConfig") || symbol.startsWith("TPipe_OllamaGridConfig") -> "distribution_grid"
            symbol == "TPipe_Bedrock_streamPipelineOutputToTerminal" -> "pipeline"
            symbol == "TPipe_CodexConfig_getManifoldMemoryHandle" ||
                symbol == "TPipe_CodexConfig_setManifoldMemoryHandle" -> "manifold"
            symbol.startsWith("TPipe_Codex") -> "codex"
            symbol == "TPipe_ManifoldDefaults_withCodex" ||
                symbol == "TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex" -> "manifold"
            symbol.startsWith("TPipe_AgentCore_") -> "agentcore"
            symbol.startsWith("TPipe_Pipe_") || symbol.startsWith("TPipe_Bedrock") ||
                symbol.startsWith("TPipe_Ollama") || symbol.startsWith("TPipe_OpenRouter") ||
                symbol.startsWith("TPipe_GenericOpenAI") || symbol.startsWith("TPipe_StateHashOptions_") -> "pipe"
            symbol.startsWith("TPipe_Pipeline") || symbol.startsWith("TPipe_PumpStation") ||
                symbol.startsWith("TPipe_Path") || symbol.startsWith("TPipe_SuperPath") -> "pipeline"
            symbol.startsWith("TPipe_Content_") || symbol.startsWith("TPipe_Binary_") ||
                symbol.startsWith("TPipe_MultimodalContent_") -> "content"
            symbol.startsWith("TPipe_ContextAccess") || symbol.startsWith("TPipe_ContextBank") ||
                symbol.startsWith("TPipe_ContextLock") ||
                symbol.startsWith("TPipe_LocalContextPersistence_") ||
                symbol.startsWith("TPipe_ContextPersistenceRegistry_") -> "memory"
            symbol.startsWith("TPipe_MetadataBank") -> "memory"
            symbol.startsWith("TPipe_Context") || symbol.startsWith("TPipe_LoreBook") ||
                symbol.startsWith("TPipe_MiniBank") || symbol.startsWith("TPipe_Todo") ||
                symbol.startsWith("TPipe_LockRequest") || symbol.startsWith("TPipe_Cache") ||
                symbol.startsWith("TPipe_Dictionary") || symbol.startsWith("TPipe_SerializedFrameEstimator_") -> "context"
            symbol.startsWith("TPipe_Converse") -> "converse"
            symbol.startsWith("TPipe_Manifold") -> "manifold"
            symbol.startsWith("TPipe_Junction") || symbol.startsWith("TPipe_DiscussionDecision") ||
                symbol.startsWith("TPipe_ParticipantOpinion") || symbol.startsWith("TPipe_VotingResult") ||
                symbol.startsWith("TPipe_ModeratorDirective") -> "junction"
            symbol.startsWith("TPipe_DistributionGridMemoryEnvelope") ||
                symbol.startsWith("TPipe_DistributionGridEnvelope") -> "distribution_grid_envelope"
            symbol.startsWith("TPipe_DistributionGrid") || symbol.startsWith("TPipe_KeyBundle") ||
                symbol.startsWith("TPipe_HealthEnvelope") || symbol.startsWith("TPipe_HealthStoreInfo") ||
                symbol.startsWith("TPipe_HealthTracesInfo") -> "distribution_grid"
            symbol.startsWith("TPipe_Splitter") -> "splitter"
            symbol.startsWith("TPipe_Connector") || symbol.startsWith("TPipe_MultiConnector") -> "connector"
            symbol.startsWith("TPipe_P2P") || symbol.startsWith("TPipe_TrustedRegistrySource") ||
                symbol.startsWith("TPipe_AuthRegistry") || symbol.startsWith("TPipe_HostedRegistry") ||
                symbol.startsWith("TPipe_PublicListingDefaults") || symbol.startsWith("TPipe_AgentDescriptor") ||
                symbol.startsWith("TPipe_AgentRequest") || symbol.startsWith("TPipe_CustomJsonSchema") ||
                symbol.startsWith("TPipe_KillSwitch") -> "p2p"
            symbol.startsWith("TPipe_Memory") || symbol.startsWith("TPipe_SecureMemoryIntrospectionTools") ||
                symbol.startsWith("TPipe_StorageMetadata") || symbol.startsWith("TPipe_StoreConfig") -> "memory"
            symbol.startsWith("TPipe_TPipeConfig_") -> "pipe_config"
            symbol.startsWith("TPipe_Truncation") -> "truncation"
            symbol.startsWith("TPipe_Trace") || symbol.startsWith("TPipe_PipeTracer_") ||
                symbol.startsWith("TPipe_FailureAnalysis") || symbol.startsWith("TPipe_RemoteTraceConfig") ||
                symbol.startsWith("TPipe_FileBackedTraceStore") || symbol.startsWith("TPipe_InMemoryTraceStore") ||
                symbol.startsWith("TPipe_HashedPassword") || symbol.startsWith("TPipe_CorsConfig") ||
                symbol.startsWith("TPipe_TlsConfig") || symbol.startsWith("TPipe_AuthConfig_") ||
                symbol.startsWith("TPipe_RateLimitConfig_") || symbol.startsWith("TPipe_CompressionConfig_") ||
                symbol.startsWith("TPipe_MetricsConfig_") || symbol.startsWith("TPipe_AuthConfigEnvelope") -> "tracing"
            symbol.startsWith("TPipe_Reasoning") || symbol.startsWith("TPipe_DefaultsReasoning") -> "reasoning"
            symbol.startsWith("TPipe_Pcp") || symbol.startsWith("TPipe_PCP") ||
                symbol.startsWith("TPipe_Function") ||
                symbol.startsWith("TPipe_Http") || symbol.startsWith("TPipe_Stdio") ||
                symbol.startsWith("TPipe_Python") || symbol.startsWith("TPipe_Kotlin") ||
                symbol.startsWith("TPipe_JavaScript") || symbol.startsWith("TPipe_CommandSecurity") ||
                symbol.startsWith("TPipe_Subprocess") || symbol.startsWith("TPipe_ReturnValue") ||
                symbol.startsWith("TPipe_ProcessName") || symbol.startsWith("TPipe_TaskProgress") ||
                symbol.startsWith("TPipe_Throwable") || symbol.startsWith("TPipe_TPipeContextOptions") -> "pcp"
            symbol.startsWith("TPipe_MCP_") -> "pipe"
            else -> "pipe"
        }
        fun symbolRequirements(symbol: String): Set<String> = when {
            symbol == "TPipe_CodexConfig_getManifoldMemoryHandle" ||
                symbol == "TPipe_CodexConfig_setManifoldMemoryHandle" -> setOf("codex", "manifold")
            symbol == "TPipe_ManifoldDefaults_withCodex" ||
                symbol == "TPipe_ManifoldDefaults_buildDefaultManagerPipelineCodex" -> setOf("codex", "manifold")
            symbol == "TPipe_PumpStationDefaults_withCodex" ||
                symbol == "TPipe_PumpStationDefaults_withCodexAndPathJson" -> setOf("codex", "pipeline")
            else -> setOf(symbolGroup(symbol))
        }
        fun isSymbolEnabled(requirements: Set<String>): Boolean = requirements.all { it in groups }
        val misGroupedSymbols = exportedSymbols.filter { symbolGroup(it) !in symbolRequirements(it) }
        check(misGroupedSymbols.isEmpty()) {
            "Every exported entrypoint must require the feature group that owns it: " +
                misGroupedSymbols.joinToString(", ")
        }
        val memoryOwnedSymbols = exportedSymbols.filter {
            it.startsWith("TPipe_ContextAccess") || it.startsWith("TPipe_ContextBank") ||
                it.startsWith("TPipe_ContextLock") || it.startsWith("TPipe_LocalContextPersistence_") ||
                it.startsWith("TPipe_ContextPersistenceRegistry_") ||
                it.startsWith("TPipe_MetadataBank") || it.startsWith("TPipe_SecureMemoryIntrospectionTools")
        }
        check(memoryOwnedSymbols.isNotEmpty() && memoryOwnedSymbols.all { symbolGroup(it) == "memory" }) {
            "ContextAccess, ContextBank, ContextLock, LocalContextPersistence, ContextPersistenceRegistry, MetadataBank, and SecureMemoryIntrospectionTools entrypoints must remain in the memory feature group"
        }
        val memoryGuardPattern = Regex("if \\(!(TpipeAbiFeatures\\.[A-Z0-9_]+)\\)")
        val bootstrapSourceLines = bootstrapSource.lines()
        val memoryGuardedSymbols = bootstrapSourceLines.flatMapIndexed { annotationIndex, annotationLine ->
            val annotatedSymbol = Regex("@CEntryPoint\\s*\\(\\s*name\\s*=\\s*\\\"(TPipe_[^\\\"]+)\\\"")
                .find(annotationLine)?.groupValues?.get(1)
                ?: return@flatMapIndexed emptyList()
            val signatureIndex = (annotationIndex..bootstrapSourceLines.lastIndex)
                .firstOrNull { bootstrapSourceLines[it].contains("public static") }
                ?: return@flatMapIndexed emptyList()
            val primaryGuard = (signatureIndex..minOf(signatureIndex + 8, bootstrapSourceLines.lastIndex))
                .firstNotNullOfOrNull { lineIndex ->
                    memoryGuardPattern.find(bootstrapSourceLines[lineIndex])?.groupValues?.get(1)
                }
            if (primaryGuard == "TpipeAbiFeatures.MEMORY") listOf(annotatedSymbol) else emptyList()
        }.distinct()
        check(memoryGuardedSymbols.isNotEmpty() && memoryGuardedSymbols.all { symbolGroup(it) == "memory" }) {
            "Every MEMORY-guarded entrypoint must stay in the memory feature group: " +
                memoryGuardedSymbols.filterNot { symbolGroup(it) == "memory" }.joinToString(", ")
        }
        val symbolRequirementSets = exportedSymbols.map(::symbolRequirements)
        val enabledSymbolLiterals = exportedSymbols.zip(symbolRequirementSets)
            .filter { (_, requirements) -> isSymbolEnabled(requirements) }
            .joinToString(",\n") { (symbol, _) -> "        \"$symbol\"" }
        val annotationPattern = Regex("@CEntryPoint\\s*\\(\\s*name\\s*=\\s*\\\"(TPipe_[^\\\"]+)\\\"")

        fun findMatchingBrace(text: String, openingIndex: Int): Int {
            var depth = 0
            var index = openingIndex
            var lineComment = false
            var blockComment = false
            var stringLiteral = false
            var charLiteral = false
            while (index < text.length) {
                val current = text[index]
                if (lineComment) {
                    if (current == '\n') lineComment = false
                } else if (blockComment) {
                    if (current == '*' && index + 1 < text.length && text[index + 1] == '/') {
                        blockComment = false
                        index++
                    }
                } else if (stringLiteral) {
                    if (current == '\\') index++
                    else if (current == '"') stringLiteral = false
                } else if (charLiteral) {
                    if (current == '\\') index++
                    else if (current == '\'') charLiteral = false
                } else {
                    when {
                        current == '/' && index + 1 < text.length && text[index + 1] == '/' -> {
                            lineComment = true
                            index++
                        }
                        current == '/' && index + 1 < text.length && text[index + 1] == '*' -> {
                            blockComment = true
                            index++
                        }
                        current == '"' -> stringLiteral = true
                        current == '\'' -> charLiteral = true
                        current == '{' -> depth++
                        current == '}' -> {
                            depth--
                            if (depth == 0) return index
                        }
                    }
                }
                index++
            }
            throw GradleException("Could not find the closing brace for a filtered TPipe ABI entrypoint")
        }

        val excludedRanges = annotationPattern.findAll(bootstrapSource)
            .mapNotNull { annotation ->
                val symbol = annotation.groupValues[1]
                if (isSymbolEnabled(symbolRequirements(symbol))) return@mapNotNull null
                val methodStart = Regex("\\bpublic\\s+static\\b")
                    .find(bootstrapSource, annotation.range.last + 1)?.range?.first
                    ?: throw GradleException("Could not find method declaration for filtered entrypoint $symbol")
                val openingBrace = bootstrapSource.indexOf('{', methodStart)
                if (openingBrace < 0) {
                    throw GradleException("Could not find method body for filtered entrypoint $symbol")
                }
                annotation.range.first..findMatchingBrace(bootstrapSource, openingBrace)
            }
            .sortedByDescending { it.first }
        val filteredBootstrapSource = excludedRanges.fold(bootstrapSource) { source, range ->
            source.removeRange(range)
        }
        fun requirementsGuard(symbol: String): String = symbolRequirements(symbol)
            .joinToString(" || ") { requirement -> "!TpipeAbiFeatures.${requirement.uppercase()}" }
        fun guardWithRequirements(symbol: String, guardLine: String): String {
            val rewritten = guardLine.replaceFirst(
                Regex("!\\s*TpipeAbiFeatures\\.[A-Z0-9_]+"),
                requirementsGuard(symbol)
            )
            val emittedTerms = mutableSetOf<String>()
            return Regex("(?: \\|\\| )?!TpipeAbiFeatures\\.[A-Z0-9_]+").replace(rewritten) { match ->
                val term = match.value.substringAfter('!')
                if (emittedTerms.add(term)) match.value else ""
            }
        }
        val bootstrapLines = filteredBootstrapSource.lines()
        var pendingSymbol: String? = null
        var signatureInProgress = false
        var rewritePrimaryGuard = false
        val transformedBootstrap = buildString {
            bootstrapLines.forEach { originalLine ->
                annotationPattern.find(originalLine)?.let {
                    pendingSymbol = it.groupValues[1]
                    signatureInProgress = false
                    rewritePrimaryGuard = false
                }
                var line = originalLine
                if (pendingSymbol != null && !signatureInProgress &&
                    originalLine.trimStart().startsWith("public static")) {
                    signatureInProgress = !originalLine.contains("{")
                    rewritePrimaryGuard = originalLine.contains("{")
                    if (rewritePrimaryGuard && originalLine.contains("if (!TpipeAbiFeatures.")) {
                        line = guardWithRequirements(pendingSymbol!!, line)
                        rewritePrimaryGuard = false
                    }
                    if (!signatureInProgress && !originalLine.contains("if (!TpipeAbiFeatures.")) {
                        rewritePrimaryGuard = true
                    }
                } else if (pendingSymbol != null && signatureInProgress && originalLine.contains("{")) {
                    signatureInProgress = false
                    rewritePrimaryGuard = true
                } else if (pendingSymbol != null && rewritePrimaryGuard &&
                    originalLine.isNotBlank()) {
                    if (line.contains("if (!TpipeAbiFeatures.")) {
                        line = guardWithRequirements(pendingSymbol!!, line)
                    }
                    rewritePrimaryGuard = false
                }
                append(line)
                append('\n')
            }
        }
        javaPackage.resolve("TpipeAbiFeatures.java").writeText(
            """
            package com.TTT.Native;

            /** Generated compile-time feature selection for the TPipe native ABI. */
            public final class TpipeAbiFeatures {
            $javaFlags

                private TpipeAbiFeatures() {
                    // utility
                }
            }
            """.trimIndent() + "\n"
        )
        javaPackage.resolve("TpipeAbiSymbols.java").writeText(
            """
            package com.TTT.Native;

            /** Generated runtime inventory of enabled @CEntryPoint symbols in TPipeBootstrap. */
            public final class TpipeAbiSymbols {
                public static final String[] ENABLED_SYMBOLS = new String[] {
            $enabledSymbolLiterals
                };

                private TpipeAbiSymbols() {
                    // utility
                }
            }
            """.trimIndent() + "\n"
        )
        val bootstrapOutput = tpipeAbiBootstrapGeneratedDir.get().asFile
        bootstrapOutput.deleteRecursively()
        bootstrapOutput.mkdirs()
        bootstrapOutput.resolve("TPipeBootstrap.java").writeText(transformedBootstrap)
        println("[generateTpipeAbiBootstrap] enabled groups: ${groups.joinToString(", ")}; symbols: ${exportedSymbols.size}")
    }
}

sourceSets {
    named("main") {
        java.srcDir(tpipeAbiGeneratedDir)
        java.exclude("**/TPipeBootstrap.java")
    }
}

tasks.named("compileKotlin") {
    dependsOn(generateTpipeAbiBootstrap)
}
tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateTpipeAbiBootstrap)
    source(tpipeAbiBootstrapGeneratedDir)
}

providers.gradleProperty("tpipeAbi.outputBaseName").orNull?.let { tpipeAbi.outputBaseName = it }
graalvmNative {
    binaries.named("main") {
        sharedLibrary = true
        imageName = tpipeAbi.outputBaseName
    }
}

val tpipeAbiPropertyOutputDir = providers.gradleProperty("tpipeAbi.outputDirectory")
    .map { rootProject.file(it) }
    .orNull
val tpipeAbiOutputDir = tpipeAbi.outputDirectory
    ?: tpipeAbiPropertyOutputDir
    ?: rootProject.layout.buildDirectory.dir("native-image").get().asFile

val printTpipeAbiClasspath by tasks.registering {
    val cp = configurations.runtimeClasspath
    description = "Prints the runtime classpath used for the native-image build."
    group = "tpipeAbi"
    doLast {
        val sep = File.pathSeparator
        println(cp.get().joinToString(sep) { it.absolutePath })
    }
}

val tpipeAbiReachabilityMetadata by tasks.registering {
    group = "tpipeAbi"
    description = "Runs the JVM with the native-image tracing agent against the TPipe tests and produces META-INF/native-image/* configs."
    dependsOn("collectReachabilityMetadata", "compileTestKotlin")

    doLast {
        val outDir = layout.buildDirectory.dir("native-reachability-metadata/tpipe").get().asFile
        outDir.deleteRecursively()
        outDir.mkdirs()
        val sep = File.pathSeparator
        val runtimeCp = configurations.runtimeClasspath.get().map { it.absolutePath }
        val testCp = configurations.testRuntimeClasspath.get().map { it.absolutePath }
        val testClasses = layout.buildDirectory.dir("classes/kotlin/test").get().asFile.absolutePath
        val mainClasses = layout.buildDirectory.dir("classes/kotlin/main").get().asFile.absolutePath
        val javaClasses = layout.buildDirectory.dir("classes/java/main").get().asFile.absolutePath
        val cp = (listOf(testClasses, mainClasses, javaClasses) + runtimeCp + testCp).joinToString(sep)
        val agentArg = "-agentlib:native-image-agent=config-output-dir=${outDir.absolutePath},experimental-class-loader-support"
        val testClassesFilter = "com.TTT.Native.NativeBridgeTest"
        println("[tpipeAbiReachabilityMetadata] running agent over $testClassesFilter with output -> ${outDir.absolutePath}")
        val cmd = listOf("java", agentArg, "-cp", cp, "org.junit.platform.console.ConsoleLauncher", "--select-class", testClassesFilter)
        val process = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().forEachLine { println("[agent] $it") }
        val exit = process.waitFor()
        println("[tpipeAbiReachabilityMetadata] agent run finished with exit=$exit")
        println("[tpipeAbiReachabilityMetadata] then: cp -r ${outDir.absolutePath}/META-INF/* TPipe-Native/src/main/resources/META-INF/")
    }
}

val tpipeAbiReflectionTestFixtures by tasks.registering(Sync::class) {
    group = "tpipeAbi"
    description = "Stages only the custom-reflection native-image integration fixtures."
    dependsOn("testClasses")
    from(layout.buildDirectory.dir("classes/kotlin/test")) {
        include("abi/fixture/embedding/**")
    }
    from(layout.buildDirectory.dir("classes/java/test")) {
        include("abi/fixture/probe/**")
    }
    into(layout.buildDirectory.dir("tpipeAbi/reflection-test-fixtures"))
}

val tpipeAbiSharedLibrary by tasks.registering {
    group = "tpipeAbi"
    description = "Builds libtpipe-abi.so by invoking native-image directly. The C-side host links against this."
    dependsOn(
        ":jar",
        "compileKotlin",
        "compileJava",
        "processResources",
        ":TPipe-Bedrock:jar",
        ":TPipe-Ollama:jar",
        ":TPipe-OpenRouter:jar",
        ":TPipe-GenericOpenAI:jar",
        ":TPipe-Codex:jar",
        ":TPipe-AgentCore:jar",
        ":TPipe-MCP:classes",
        ":TPipe-Defaults:jar",
        ":TPipe-TraceServer:jar",
        ":TPipe-Tuner:jar"
    )
    if (providers.gradleProperty("tpipeAbi.includeReflectionTestFixtures")
            .map(String::toBoolean)
            .orElse(false)
            .get()) {
        dependsOn(tpipeAbiReflectionTestFixtures)
    }

    val classpathProvider = configurations.runtimeClasspath
    val mainClasses = layout.buildDirectory.dir("classes/kotlin/main")
    val javaClasses = layout.buildDirectory.dir("classes/java/main")
    val outputDir = tpipeAbiOutputDir

    doLast {
        outputDir.mkdirs()
        val sep = File.pathSeparator
        val graalvmLib = System.getenv("JAVA_HOME")?.let { File(it, "lib/graalvm") }
        val graalvmLibEntries = if (graalvmLib != null && graalvmLib.exists()) {
            graalvmLib.listFiles { f -> f.extension == "jar" }?.map { it.absolutePath } ?: emptyList()
        } else emptyList()
        val resourcesDir = layout.buildDirectory.dir("resources/main").get().asFile
        val selectedFeatureGroups = configuredTpipeAbiGroups()
        val nativeImageResourcesDir = if (selectedFeatureGroups.containsAll(tpipeAbiFeatureGroups)) {
            resourcesDir
        } else {
            val stagedResources = layout.buildDirectory.dir(
                "tpipeAbi/native-image-resources/${selectedFeatureGroups.sorted().joinToString("-")}"
            ).get().asFile
            if (stagedResources.exists()) {
                stagedResources.deleteRecursively()
            }
            if (!resourcesDir.exists()) {
                throw GradleException("Processed TPipe resources are missing: ${resourcesDir.absolutePath}")
            }
            resourcesDir.copyRecursively(stagedResources, overwrite = true)

            val reflectionGroupMapFile = file(
                "src/main/resources/META-INF/native-image/com.TTT/TPipe/1.0.0/abi-reflection-feature-groups.properties"
            )
            val reflectionGroupMap = Properties().apply {
                reflectionGroupMapFile.inputStream().use { stream -> load(stream) }
            }
            fun selectedClassName(className: String): Boolean {
                val matchingPrefix = reflectionGroupMap.stringPropertyNames()
                    .filter { prefix ->
                        className.startsWith(prefix) || className == prefix.removeSuffix(".")
                    }
                    .maxByOrNull(String::length)
                    ?: return true
                val requirements = reflectionGroupMap.getProperty(matchingPrefix, "").trim()
                if (requirements == "*") return false
                return requirements.split(',').any { it.trim() in selectedFeatureGroups }
            }
            fun classNamesInType(type: Any?): List<String> = when (type) {
                is String -> listOf(type)
                is Map<*, *> -> type.values.flatMap(::classNamesInType)
                is Iterable<*> -> type.flatMap(::classNamesInType)
                else -> emptyList()
            }

            val metadataRelativePath =
                "META-INF/native-image/com.TTT/TPipe/1.0.0/reachability-metadata.json"
            val originalMetadata = resourcesDir.resolve(metadataRelativePath)
            val stagedMetadata = stagedResources.resolve(metadataRelativePath)
            if (!originalMetadata.isFile || !stagedMetadata.parentFile.exists()) {
                throw GradleException("TPipe Native Image reflection metadata is missing: ${originalMetadata.absolutePath}")
            }
            @Suppress("UNCHECKED_CAST")
            val metadata = groovy.json.JsonSlurper().parse(originalMetadata) as MutableMap<String, Any?>
            var removedMetadataEntries = 0
            for (sectionName in listOf("reflection", "jni", "serialization")) {
                @Suppress("UNCHECKED_CAST")
                val entries = metadata[sectionName] as? MutableList<Any?> ?: continue
                val before = entries.size
                entries.removeAll { entry ->
                    val entryType = (entry as? Map<*, *>)?.get("type")
                    classNamesInType(entryType).any { !selectedClassName(it) }
                }
                removedMetadataEntries += before - entries.size
            }
            stagedMetadata.writeText(
                groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(metadata)) + "\n"
            )
            val proxyConfigRelativePath =
                "META-INF/native-image/com.TTT/TPipe/1.0.0/proxy-config.json"
            val originalProxyConfig = resourcesDir.resolve(proxyConfigRelativePath)
            val stagedProxyConfig = stagedResources.resolve(proxyConfigRelativePath)
            if (originalProxyConfig.isFile && stagedProxyConfig.parentFile.exists()) {
                @Suppress("UNCHECKED_CAST")
                val proxyEntries = groovy.json.JsonSlurper().parse(originalProxyConfig) as MutableList<Any?>
                val proxyEntriesBefore = proxyEntries.size
                proxyEntries.removeAll { entry ->
                    classNamesInType(entry).any { !selectedClassName(it) }
                }
                stagedProxyConfig.writeText(
                    groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(proxyEntries)) + "\n"
                )
                println(
                    "[tpipeAbiSharedLibrary] filtered ${proxyEntriesBefore - proxyEntries.size} " +
                        "unselected dynamic-proxy metadata entries"
                )
            }
            println(
                "[tpipeAbiSharedLibrary] filtered $removedMetadataEntries disabled reflection/JNI/serialization " +
                    "metadata entries for: ${selectedFeatureGroups.sorted().joinToString(", ")}"
            )
            stagedResources
        }
        val mcpBuild = project(":TPipe-MCP").layout.buildDirectory
        val mcpClasses = mcpBuild.dir("classes/kotlin/main").get().asFile
        val mcpJavaClasses = mcpBuild.dir("classes/java/main").get().asFile
        val mcpResources = mcpBuild.dir("resources/main").get().asFile
        val includeMcpRuntime = selectedFeatureGroups.any { it in setOf("pipe", "pcp", "agentcore") }
        val mcpClasspathEntries = if (includeMcpRuntime) {
            listOf(mcpClasses, mcpJavaClasses, mcpResources)
        } else {
            emptyList()
        }
        val configuredReflectionClasspath = providers.gradleProperty("tpipeAbi.reflectionClasspath")
            .orElse(tpipeAbi.reflectionClasspath)
            .get()
        val includeReflectionTestFixtures = providers.gradleProperty("tpipeAbi.includeReflectionTestFixtures")
            .map(String::toBoolean)
            .orElse(false)
            .get()
        val configuredReflectionClasspathEntries = configuredReflectionClasspath
            .split(File.pathSeparatorChar)
            .map(String::trim)
            .filter(String::isNotEmpty)
            .map { rootProject.file(it).absoluteFile }
            .distinctBy { it.absolutePath }
        val reflectionClasspathEntries = (configuredReflectionClasspathEntries + if (includeReflectionTestFixtures) {
            listOf(layout.buildDirectory.dir("tpipeAbi/reflection-test-fixtures").get().asFile)
        } else {
            emptyList()
        }).distinctBy { it.absolutePath }
        reflectionClasspathEntries.forEach { entry ->
            if (!entry.exists()) {
                throw GradleException("TPipe ABI reflection classpath entry does not exist: ${entry.absolutePath}")
            }
        }
        val projectArtifactFeatureGroups = mapOf(
            "TPipe-Bedrock" to setOf("pipe", "pipeline", "manifold", "distribution_grid"),
            "TPipe-Ollama" to setOf("pipe", "pipeline", "manifold", "distribution_grid"),
            "TPipe-OpenRouter" to setOf("pipe", "pipeline", "manifold", "distribution_grid"),
            "TPipe-GenericOpenAI" to setOf("pipe", "pipeline", "manifold", "distribution_grid", "codex"),
            "TPipe-Codex" to setOf("codex"),
            "TPipe-AgentCore" to setOf("agentcore"),
            "TPipe-Defaults" to setOf("pipe", "pipeline", "manifold", "distribution_grid", "p2p", "reasoning", "codex"),
            "TPipe-MCP" to setOf("pipe", "pcp"),
            "TPipe-TraceServer" to setOf("tracing"),
            "TPipe-Tuner" to setOf("pipe")
        )
        fun owningTpipeProject(file: File): String? = projectArtifactFeatureGroups.keys.firstOrNull { projectName ->
            file.name == "$projectName.jar" || file.name.startsWith("$projectName-")
        }
        val resolvedRuntimeArtifacts = classpathProvider.get()
        val runtimeEntries = resolvedRuntimeArtifacts
            .filterNot {
                it.name == "TPipe-MCP-1.0.0-all.jar"
            }
            .filter { artifact ->
                val projectName = owningTpipeProject(artifact) ?: return@filter true
                projectArtifactFeatureGroups.getValue(projectName).any(selectedFeatureGroups::contains)
            }
        val excludedProjectArtifacts = resolvedRuntimeArtifacts
            .mapNotNull { artifact ->
                val projectName = owningTpipeProject(artifact) ?: return@mapNotNull null
                if (projectArtifactFeatureGroups.getValue(projectName).any(selectedFeatureGroups::contains)) {
                    null
                } else {
                    artifact.name
                }
            }
        if (excludedProjectArtifacts.isNotEmpty()) {
            println(
                "[tpipeAbiSharedLibrary] excluded unselected TPipe project artifacts: " +
                    excludedProjectArtifacts.sorted().joinToString(", ")
            )
        }
        val cp = listOf(
            mainClasses.get().asFile,
            javaClasses.get().asFile,
            nativeImageResourcesDir,
        ) + mcpClasspathEntries + reflectionClasspathEntries + runtimeEntries + graalvmLibEntries
        val classpath = cp.joinToString(sep)
        val reflectionRegistrationEnabled = providers.gradleProperty("tpipeAbi.reflectionRegistration")
            .map(String::toBoolean)
            .orElse(true)
            .get()
        val optimizationLevel = providers.gradleProperty("tpipeAbi.optimization")
            .orElse("2")
            .get()
        require(optimizationLevel in setOf("b", "0", "1", "2", "3", "s")) {
            "Unsupported tpipeAbi.optimization '$optimizationLevel'; expected b, 0, 1, 2, 3, or s"
        }
        val nativeImageGc = providers.gradleProperty("tpipeAbi.gc")
            .orElse("Parallel")
            .get()
        require(nativeImageGc in setOf("Serial", "Parallel")) {
            "Unsupported tpipeAbi.gc '$nativeImageGc'; expected Serial or Parallel"
        }
        val nativeFeatures = buildList {
            add("com.TTT.Native.TpipeAbiForeignRegistrationFeature")
            if (reflectionRegistrationEnabled) {
                add("com.TTT.Native.TpipeAbiReflectionRegistrationFeature")
            }
        }.joinToString(",")
        val configuredReflectionPrefixes = providers.gradleProperty("tpipeAbi.reflectionPrefixes")
            .orElse(tpipeAbi.reflectionPrefixes)
            .get()
        val configuredReflectionClasspathProperty = reflectionClasspathEntries
            .joinToString(sep) { it.absolutePath }
        val command = buildList {
            addAll(
                listOf(
                    "native-image",
                    "--shared",
                    "--no-fallback",
                    "-H:+UnlockExperimentalVMOptions",
                    "-H:+ForeignAPISupport",
                    "-H:CompilationExpirationPeriod=900",
                    "-O$optimizationLevel",
                    "-J-Dtpipe.abi.classpath=$classpath",
                ),
            )
            if (configuredReflectionPrefixes.isNotBlank()) {
                add("-J-Dtpipe.abi.reflectionPrefixes=$configuredReflectionPrefixes")
            }
            if (configuredReflectionClasspathProperty.isNotBlank()) {
                add("-J-Dtpipe.abi.reflectionClasspath=$configuredReflectionClasspathProperty")
            }
            addAll(
                listOf(
                    "--features=$nativeFeatures",
                    "-H:Name=${tpipeAbiNativeImageName(tpipeAbi.outputBaseName)}",
                    "-H:Path=${outputDir.absolutePath}",
                    "-cp", classpath,
                ),
            )
        }
        println("[tpipeAbiSharedLibrary] classpath entries: ${cp.size}")
        println("[tpipeAbiSharedLibrary] invoking native-image directly (bypassing plugin DSL due to classpath-order bug)")
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .also { p ->
                val nativeImageHeap = System.getenv("TPIPE_NATIVE_IMAGE_HEAP") ?: "8g"
                val nativeImageProcessors = System.getenv("TPIPE_NATIVE_IMAGE_PROCESSORS") ?: "1"
                val nativeImageGcOptions = if (nativeImageGc == "Serial") {
                    listOf("-J-XX:-UseParallelGC", "-J-XX:+UseSerialGC")
                } else {
                    listOf("-J-XX:+UseParallelGC")
                }
                p.environment()["NATIVE_IMAGE_OPTIONS"] = listOf(
                    "-J-Xmx$nativeImageHeap",
                    *nativeImageGcOptions.toTypedArray(),
                    "-J-XX:ActiveProcessorCount=$nativeImageProcessors",
                    "--enable-native-access=ALL-UNNAMED",
                    "--add-exports=jdk.internal.vm.compiler/com.oracle.svm.util=ALL-UNNAMED",
                    "--add-exports=jdk.internal.vm.compiler/com.oracle.svm.configure.config=ALL-UNNAMED",
                    "--add-exports=jdk.graal.compiler/jdk.graal.compiler.util.json=ALL-UNNAMED",
                    "--add-exports=org.graalvm.nativeimage.base/com.oracle.svm.util=ALL-UNNAMED",
                    "--add-opens=org.graalvm.nativeimage.base/com.oracle.svm.util=ALL-UNNAMED",
                    "--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.core=ALL-UNNAMED",
                    "--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.core.c=ALL-UNNAMED",
                    "--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.core.c.function=ALL-UNNAMED",
                    "--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.core.jni.headers=ALL-UNNAMED",
                    "--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.core.jni=ALL-UNNAMED",
                    "--add-opens=io.ktor.network.selector/io.ktor.network.selector=ALL-UNNAMED",
                    "--add-exports=io.ktor.network.selector/io.ktor.network.selector=ALL-UNNAMED",
                    "--add-opens=io.ktor.network.selector/jdk.internal.misc=ALL-UNNAMED",
                    "--initialize-at-build-time=ch.qos.logback,org.slf4j,org.xml.sax.helpers"
                ).joinToString(" ")
            }
            .start()
        process.inputStream.bufferedReader().forEachLine { println("[native-image] $it") }
        val exit = process.waitFor()
        if (exit != 0) {
            throw GradleException("native-image exited with code $exit")
        }
        val sharedLibrary = outputDir.resolve(tpipeAbiSharedLibraryFileName(tpipeAbi.outputBaseName))
        if (!sharedLibrary.isFile) {
            throw GradleException(
                "native-image completed but did not produce the expected shared library: ${sharedLibrary.absolutePath}"
            )
        }
        println("[tpipeAbiSharedLibrary] produced: ${sharedLibrary.absolutePath}")
    }
}
