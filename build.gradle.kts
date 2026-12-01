@file:OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.api.GradleException
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.tasks.SourceSetContainer
import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.authentication.http.BasicAuthentication
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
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

/**
 * GraalVM Native shared-library support is implemented through the ABI bootstrap and
 * feature-selection tasks below. Platform-specific native-image builds remain an
 * artifact-validation concern for each target OS and architecture.
 */

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlin.plugin.serialization)
    alias(libs.plugins.shadow)
    alias(libs.plugins.dokka)
    alias(libs.plugins.graalvm.native)
    `maven-publish`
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

allprojects {
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                languageVersion.set(KotlinVersion.KOTLIN_2_3)
                apiVersion.set(KotlinVersion.KOTLIN_2_3)
            }
            abiValidation { }
        }
    }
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
        throw GradleException("TPipe ABI groups cannot be excluded: ${missingRequired.sorted().joinToString(", ")}")
    }
    return selected
}
java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(24))   // compileJava → 24
    }
    withSourcesJar()
    // No `withJavadocJar()` — Gradle's stock Javadoc tool rejects Kotlin
    // source files (`.kt` extension) and produces a 261-byte stub jar.
    // The `-javadoc.jar` artifact is built by Dokka instead, via the
    // `dokkaJavadoc` task defined below.
}

// Dokka produces a real Java-tooling-compatible `-javadoc.jar` containing
// HTML pages generated from Kotlin source (KDoc → HTML). The output jar
// shape matches what javadoc would emit, so consumers' IDEs pick it up
// automatically when published alongside the main jar.
tasks.named<org.jetbrains.dokka.gradle.DokkaTask>("dokkaJavadoc") {
    dokkaSourceSets.configureEach {
        sourceRoots.from("src/main/kotlin")
        jdkVersion.set(24)
        // KDoc on root-level files (Application.kt, Routing.kt,
        // Serialization.kt) that declare `package com.TTT` lives at
        // a path that doesn't match — Dokka handles this gracefully
        // (it documents them under the synthetic `com.TTT` package)
        // without the "illegal package name" errors Gradle's javadoc
        // task emits.
    }
}

// Wire Dokka into the javadoc jar slot so the published artifact set
// includes `-javadoc.jar` as consumers expect.
val dokkaTask = tasks.named<org.jetbrains.dokka.gradle.DokkaTask>("dokkaJavadoc")
val javadocJar by tasks.registering(Jar::class) {
    group = "documentation"
    description = "Assembles the -javadoc.jar artifact from Dokka's HTML output."
    archiveClassifier.set("javadoc")
    from(dokkaTask.flatMap { it.outputDirectory })
    dependsOn(dokkaTask)
}

kotlin {
    // Native ABI work must not silently remove or break the public JVM surface.
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation { }

    // Pick a JDK 24 toolchain for kotlinc itself
    jvmToolchain(24)

    // Emit 24-bytecode
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_24)                   // compileKotlin → 24
    }
}

// Bundle LICENSE into the main JAR so published artifacts include it
val licenseJar by tasks.registering(Jar::class) {
    archiveClassifier.set("license")
    from(rootProject.file("LICENSE"))
}

artifacts {
    add("archives", licenseJar)
}

group = "com.TTT"
version = "1.0.0"

application {
    mainClass = "com.TTT.ApplicationKt"
}

repositories {
    mavenCentral()
}

dependencies {
    // Server
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.netty)
    implementation("org.jetbrains.kotlinx:kotlinx-io-core:0.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    // Client
    implementation("io.ktor:ktor-client-core:${libs.versions.ktor.version.get()}")
    implementation("io.ktor:ktor-client-cio:${libs.versions.ktor.version.get()}")
    implementation("io.ktor:ktor-client-content-negotiation:${libs.versions.ktor.version.get()}")

    // Scripting
    implementation(kotlin("scripting-common"))
    implementation(kotlin("scripting-jvm"))
    implementation(kotlin("scripting-jvm-host"))
    implementation(kotlin("reflect"))

    // Logging
    implementation(libs.logback.classic)

    // TPipe-MCP for server hosting modes
    // Using runtimeOnly to avoid circular dependency at compile time.
    testImplementation(project(":TPipe-MCP"))

    // TPipe-Bedrock provider module — needed at runtime so the
    // BEDROCK_PIPE HandleKind can Class.forName("bedrockPipe.BedrockPipe")
    // and instantiate real BedrockPipe instances from the C ABI.
    // runtimeOnly keeps it off the compile classpath.
    // Added in cycle 209.
    runtimeOnly(project(":TPipe-Bedrock"))

    // TPipe-Ollama provider module — needed at runtime so the
    // OLLAMA_PIPE HandleKind can Class.forName("ollamaPipe.OllamaPipe")
    // and instantiate real OllamaPipe instances from the C ABI.
    // Added in cycle 210.
    runtimeOnly(project(":TPipe-Ollama"))

    // TPipe-OpenRouter provider module — needed at runtime
    // so the OPEN_ROUTER_PIPE HandleKind can Class.forName
    // and instantiate real OpenRouterPipe instances.
    // Added in cycle 211.
    runtimeOnly(project(":TPipe-OpenRouter"))

    // TPipe-GenericOpenAI provider module — needed at runtime
    // so the GENERIC_OPENAI_PIPE HandleKind can Class.forName
    // and instantiate real GenericOpenAIPipe instances.
    // Added in cycle 212.
    runtimeOnly(project(":TPipe-GenericOpenAI"))

    // Codex provider; native-image classpath filtering keeps it out unless selected.
    runtimeOnly(project(":TPipe-Codex"))

    // AgentCore APIs are present on the JVM runtime classpath and are independently selectable in Native Image.
    runtimeOnly(project(":TPipe-AgentCore"))

    // TPipe-MCP module — needed at runtime so the
    // MCP_JSON_RPC_REQUEST/RESPONSE/ERROR HandleKinds can
    // Class.forName the JsonRpcRequest/Response/Error classes
    // and parse JSON-RPC envelopes from the C ABI.
    // Added in cycle 213.
    runtimeOnly(project(":TPipe-MCP"))

    // TPipe-Defaults module — needed at runtime so the
    // BEDROCK_CONFIGURATION and OLLAMA_CONFIGURATION
    // HandleKinds can Class.forName and instantiate the
    // configuration data classes from the C ABI.
    // Added in cycle 214.
    runtimeOnly(project(":TPipe-Defaults"))

    // TPipe-TraceServer module — needed at runtime so the
    // TRACE_PAYLOAD HandleKind can Class.forName and
    // instantiate TracePayload data class instances.
    // Added in cycle 215.
    runtimeOnly(project(":TPipe-TraceServer"))

    // TPipe-Tuner module — needed at runtime so the
    // tunerGetDefaultTestString entry point can
    // Class.forName("com.TTT.Tuner.TunerApp") and reflect
    // into the private DEFAULT_TEST_STRING constant.
    // Added in cycle 216.
    runtimeOnly(project(":TPipe-Tuner"))

    // MCP Server Hosting
    implementation("io.modelcontextprotocol:kotlin-sdk:0.11.1")
    implementation("io.ktor:ktor-server-cio:3.3.3")
    implementation("io.ktor:ktor-server-auth:3.3.3")

    // Testing
    testImplementation(libs.ktor.server.test.host)
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testImplementation("org.junit.platform:junit-platform-launcher:1.11.4")
    testImplementation("org.junit.vintage:junit-vintage-engine:5.11.4")

    testImplementation(project(":TPipe-GenericOpenAI"))
    testImplementation(project(":TPipe-Codex"))
    // Live-LLM test dependencies (only used by PumpStationLiveLLMTest when TPIPE_LIVE_LLM_TEST=true)
    testImplementation(project(":TPipe-Defaults"))
    testImplementation(project(":TPipe-OpenRouter"))
    implementation(libs.graalvm.sdk)
    implementation(libs.graalvm.nativeimage)
    implementation(libs.graalvm.word)
    implementation(libs.graalvm.collections)
    testImplementation(project(":TPipe-Ollama"))
    testImplementation(project(":TPipe-Bedrock"))
}

tasks.test {
    useJUnitPlatform()
    val testHeapSize = (project.findProperty("testHeapSize") as String?) ?: "512m"
    jvmArgs("-Xmx$testHeapSize")
    // JDWP listener for debugging the test JVM (only when TPIPE_TEST_JDWP_PORT is set).
    // attach via: jdb -sourcepath src/main/kotlin -connect com.sun.jdi.SocketAttach:hostname=localhost,port=$PORT
    val debugPort = System.getenv("TPIPE_TEST_JDWP_PORT")
    if (debugPort != null) {
        val suspend = System.getenv("TPIPE_TEST_JDWP_SUSPEND") ?: "n"
        jvmArgs("-agentlib:jdwp=transport=dt_socket,server=y,suspend=$suspend,address=*:$debugPort")
        println("[build.gradle.kts] test JVM JDWP listener enabled on port $debugPort (suspend=$suspend)")
    }

    // TPipe-MCP's `jar` task is an uber-JAR (`-all`) that shades its whole
    // dependency tree. Placed on the test classpath as a project dependency it
    // shadows every library it bundles — notably kotlinx-coroutines, whose
    // shaded BuildersKt predates the `runBlocking` -> `runBlockingK` rename —
    // so any test calling runBlocking dies with
    // `NoSuchMethodError: kotlinx.coroutines.BuildersKt.runBlockingK$default`.
    // Consume MCP's compiled classes directly instead of its assembled jar.
    // Mirrors the shadowJar wiring in agentcore-live-smoke/build.gradle.kts.
    dependsOn(":TPipe-MCP:classes")
    classpath = classpath.filter { !it.name.endsWith("-all.jar") } +
        files(
            project(":TPipe-MCP").layout.buildDirectory.dir("classes/kotlin/main"),
            project(":TPipe-MCP").layout.buildDirectory.dir("resources/main")
        )
}

// =====================================================================
// CodeArtifact publishing — Community edition. The Startup branch keeps its
// own Startup-specific POM name, description, and repository URL.
// Internal `com.TTT:1.0.0` stays for inter-module resolution. Consumer-
// facing published coord is `com.github.ten-trillion-triangles:TPipe:<version>`.
// =====================================================================

val bundleProjects = subprojects.filter { it.name != "agentcore-live-smoke" }

publishing {
    publications {
        create<MavenPublication>("maven") {
            groupId = "com.github.ten-trillion-triangles"
            artifactId = "TPipe"
            version = (project.findProperty("publishVersion") as String?) ?: project.version.toString()
            pom {
                name.set("TPipe (Community)")
                description.set("TPipe - Agent Operating Environment for LLM orchestration - Community tier")
                packaging = "jar"
            }
            from(components["shadow"])
            artifact(tasks.named("sourcesJar"))
            artifact(tasks.named("licenseJar"))
            artifact(tasks.named("javadocJar"))
        }
    }
    repositories {
        maven {
            name = "CodeArtifact"
            val repoUrl = (project.findProperty("codeArtifactRepoUrl") as String?)
                ?: "https://tpipe-521369004927.d.codeartifact.us-east-1.amazonaws.com/maven/tpipe-startup-maven/"
            url = uri(repoUrl)
            authentication {
                create<BasicAuthentication>("basic")
            }
            credentials {
                username = "aws"
                // Lazy resolution — password is only read at publish time, not at config time.
                password = providers.environmentVariable("CODEARTIFACT_AUTH_TOKEN")
                    .orElse(providers.gradleProperty("codeArtifactAuthToken"))
                    .getOrElse("")
            }
        }
        maven {
            name = "CompatibilityRepository"
            url = uri(layout.buildDirectory.dir("compatibility-maven"))
        }
    }
}

//================================================================================
// Aggregate TPipe bundle
//================================================================================

fun dependencyVersionParts(version: String): List<Int>
{
    return version.split(Regex("[^0-9]+"))
        .filter { it.isNotEmpty() }
        .map { it.toInt() }
}

fun preferredAggregateDependencyVersion(current: String?, candidate: String): String
{
    if(current == null)
    {
        return candidate
    }
    val currentParts = dependencyVersionParts(current)
    val candidateParts = dependencyVersionParts(candidate)
    val partCount = maxOf(currentParts.size, candidateParts.size)
    for(index in 0 until partCount)
    {
        val currentPart = currentParts.getOrElse(index) { 0 }
        val candidatePart = candidateParts.getOrElse(index) { 0 }
        if(candidatePart > currentPart)
        {
            return candidate
        }
        if(candidatePart < currentPart)
        {
            return current
        }
    }
    return current
}

gradle.projectsEvaluated {
    val shadowConfiguration = rootProject.configurations.getByName("shadow")
    rootProject.configurations.findByName("compileClasspath")?.let { compileClasspath ->
        compileClasspath.setExtendsFrom(
            compileClasspath.extendsFrom.filterNot { it == shadowConfiguration }
        )
    }
    val aggregateDependencies = linkedMapOf<Pair<String, String>, String>()
    (listOf(rootProject) + bundleProjects).forEach { module ->
        module.configurations.findByName("runtimeClasspath")?.allDependencies
            ?.filterNot { dependency ->
                dependency is ProjectDependency ||
                    (dependency as? ExternalModuleDependency)
                        ?.attributes
                        ?.getAttribute(Category.CATEGORY_ATTRIBUTE)
                        ?.name == Category.REGULAR_PLATFORM
            }
            ?.forEach { dependency ->
                val group = dependency.group
                    ?: throw GradleException("Aggregate dependency ${dependency.name} has no group")
                val version = dependency.version
                    ?: if(group == "org.jetbrains.kotlin")
                    {
                        libs.versions.kotlin.version.get()
                    }
                    else
                    {
                        throw GradleException(
                            "Aggregate dependency $group:${dependency.name} has no version"
                        )
                    }
                val key = group to dependency.name
                aggregateDependencies[key] = preferredAggregateDependencyVersion(
                    aggregateDependencies[key],
                    version
                )
            }
    }
    aggregateDependencies.forEach { (coordinate, version) ->
        shadowConfiguration.dependencies.add(
            rootProject.dependencies.create("${coordinate.first}:${coordinate.second}:$version")
        )
    }
}

tasks.named<Jar>("jar")
{
    archiveClassifier.set("thin")
}

tasks.named<ShadowJar>("shadowJar")
{
    dependsOn(bundleProjects.map { it.tasks.named("jar") })
    archiveClassifier.set("")
    archiveFileName.set("${project.name}-${project.version}.jar")
    from({
        zipTree(tasks.named<Jar>("jar").get().archiveFile)
    }) {
        include("META-INF/com.TTT_TPipe.kotlin_module")
        eachFile {
            if (path == "META-INF/com.TTT_TPipe.kotlin_module") {
                path = "META-INF/TPipe.kotlin_module"
            }
        }
    }
    bundleProjects.forEach { module ->
        from(module.extensions.getByType<SourceSetContainer>().named("main").get().output)
    }
    configurations = emptyList()
}

val aggregateDependencyBoundaryCheck = tasks.register("aggregateDependencyBoundaryCheck")
{
    group = "verification"
    description = "Verifies the aggregate JAR does not embed third-party runtime classes."
    dependsOn(tasks.named("shadowJar"), tasks.named("generatePomFileForMavenPublication"))
    doLast {
        val archive = tasks.named<ShadowJar>("shadowJar").get().archiveFile.get().asFile
        val embeddedSerializationClasses = zipTree(archive)
            .matching { include("kotlinx/serialization/**/*.class") }
            .files
        if(embeddedSerializationClasses.isNotEmpty())
        {
            throw GradleException(
                "Aggregate JAR embeds kotlinx.serialization classes: " +
                    embeddedSerializationClasses.joinToString()
            )
        }

        val pom = layout.buildDirectory.file("publications/maven/pom-default.xml").get().asFile
        val pomText = pom.readText()
        val requiredDependencies = listOf(
            "kotlinx-serialization-core-jvm",
            "kotlinx-serialization-json-jvm"
        )
        val missingDependencies = requiredDependencies.filterNot { artifactId ->
            pomText.contains("<artifactId>$artifactId</artifactId>")
        }
        if(missingDependencies.isNotEmpty())
        {
            throw GradleException(
                "Aggregate POM is missing external serialization dependencies: " +
                    missingDependencies.joinToString()
            )
        }
        if(pomText.contains("<artifactId>TPipe-Codex</artifactId>"))
        {
            throw GradleException("Aggregate POM must not require bundled TPipe-Codex")
        }
    }
}

tasks.named("check")
{
    dependsOn(aggregateDependencyBoundaryCheck)
}

tasks.named<Jar>("sourcesJar")
{
    duplicatesStrategy = org.gradle.api.file.DuplicatesStrategy.EXCLUDE
    bundleProjects.forEach { module ->
        from(module.file("src/main/kotlin"))
        from(module.file("src/main/java"))
    }
}

tasks.named<org.jetbrains.dokka.gradle.DokkaTask>("dokkaJavadoc")
{
    dokkaSourceSets.configureEach {
        sourceRoots.from(bundleProjects.map { it.file("src/main/kotlin") })
    }
}

val packagingSmokeMain = "com.TTT.PipeContextProtocol.KotlinPackagingSmokeMain"
val compatibilityVersion = "1.0.0-compatibility"

val kotlinPackagingSmokeRunnerJar by tasks.registering(Jar::class) {
    group = "verification"
    description = "Builds the isolated runner used by the shadow-JAR Kotlin scripting smoke test."
    archiveClassifier.set("kotlin-packaging-smoke-runner")
    from(sourceSets.test.get().output)
    manifest {
        attributes["Main-Class"] = packagingSmokeMain
    }
    dependsOn(tasks.named("testClasses"))
}

tasks.register<JavaExec>("kotlinScriptingThinJarSmoke") {
    group = "verification"
    description = "Executes Kotlin PCP scripting from the thin TPipe JAR and its runtime classpath."
    dependsOn(tasks.named("jar"), tasks.named("testClasses"))
    mainClass.set(packagingSmokeMain)
    classpath = files(
        tasks.named("jar"),
        sourceSets.test.get().output,
        configurations.testRuntimeClasspath
    )
}

tasks.register<JavaExec>("kotlinScriptingShadowJarSmoke") {
    group = "verification"
    description = "Executes Kotlin PCP scripting from the shadow JAR and isolated smoke runner."
    dependsOn(tasks.named("shadowJar"), kotlinPackagingSmokeRunnerJar)
    mainClass.set(packagingSmokeMain)
    classpath = files(tasks.named("shadowJar"), kotlinPackagingSmokeRunnerJar)
}

tasks.named<ShadowJar>("shadowJar") {
    // Fat-JAR module descriptors cause K2 scripting to resolve unrelated
    // standard-library packages through embedded dependency modules.
    exclude("module-info.class")
    exclude("META-INF/versions/**/module-info.class")
    // kotlin-scripting-jvm-host contains an unused JSR-223 adapter in the
    // same host artifact. The production backend uses BasicJvmScriptingHost;
    // keep the release archive free of the legacy adapter and its compiler
    // bridge while leaving the dependency available to the thin-JAR runtime.
    exclude("kotlin/script/experimental/jvmhost/jsr223/**")
    exclude("org/jetbrains/kotlin/cli/common/repl/*Jsr223*")
}

tasks.register("kotlinJsrAbsenceCheck") {
    group = "verification"
    description = "Rejects Kotlin JSR-223 providers or service descriptors in release archives."
    val mcpJar = project(":TPipe-MCP").tasks.named<Jar>("jar")
    dependsOn(tasks.named("jar"), tasks.named("shadowJar"), mcpJar)
    doLast {
        val forbiddenRuntimeArtifacts = configurations.runtimeClasspath.get().resolve().filter { file ->
            file.name.contains("kotlin-scripting-jsr223", ignoreCase = true)
        }
        if(forbiddenRuntimeArtifacts.isNotEmpty())
        {
            throw GradleException(
                "Kotlin JSR-223 dependency found on runtimeClasspath: ${forbiddenRuntimeArtifacts.joinToString()}"
            )
        }

        val archives = listOf(
            tasks.named<Jar>("jar").get().archiveFile.get().asFile,
            tasks.named<Jar>("shadowJar").get().archiveFile.get().asFile,
            mcpJar.get().archiveFile.get().asFile
        )
        val forbiddenEntries = listOf(
            "KotlinJsr223",
            "kotlin-scripting-jsr223",
            "META-INF/services/javax.script.ScriptEngineFactory"
        )
        archives.forEach { archive ->
            val matches = zipTree(archive).files.filter { file ->
                forbiddenEntries.any { forbidden -> file.path.contains(forbidden) }
            }
            if(matches.isNotEmpty())
            {
                throw GradleException("Kotlin JSR provider content found in ${archive.name}: ${matches.joinToString()}")
            }
        }
    }
}

tasks.register<GradleBuild>("publishCompatibilityArtifact") {
    group = "verification"
    description = "Publishes the TPipe compatibility artifact into build/compatibility-maven."
    tasks = listOf("publishMavenPublicationToCompatibilityRepository")
    startParameter.projectProperties["publishVersion"] = compatibilityVersion
}

tasks.register("consumerCompatibilityTest") {
    group = "verification"
    description = "Builds the independent Java 24 and Kotlin consumer fixtures."
    dependsOn(tasks.named("publishCompatibilityArtifact"))
    doLast {
        val fixtureRoots = listOf(
            rootProject.file("compatibility-tests/java24-consumer"),
            rootProject.file("compatibility-tests/kotlin-2.3.21-consumer"),
            rootProject.file("compatibility-tests/kotlin-2.4.10-consumer")
        )
        fixtureRoots.forEach { fixtureRoot ->
            exec {
                workingDir = fixtureRoot
                commandLine("../../gradlew", "run", "--no-daemon", "--console=plain")
            }
        }
    }
}

// The kotlin 2.2.20 serialization compiler plugin previously refused to compile
// CoercionTest and JsonRepairTest because it could not read the kotlinx-serialization-core
// version from the classpath. With the Kotlin 2.3 readiness test set in place
// (see .hermes/plans/kotlin-23-test-readiness/plan.md) we are NOT removing the
// quarantine here — these tests still fail to compile under Kotlin 2.2.20 and
// that is a pre-existing on-main condition, not a regression from this plan.
// Re-enabling them is a separate task for the actual Kotlin 2.3 upgrade.
sourceSets.test {
    kotlin.exclude(
        "**/CoercionTest.kt",
        "**/JsonRepairTest.kt"
    )
}

// =====================================================================
// TPipe GraalVM Native ABI build wiring
// =====================================================================
//
// The C ABI lives in src/main/{java,kotlin}/com/TTT/Native/ and is exposed
// via @CEntryPoint declarations. The Kotlin/Java classes are compiled by
// the normal `compileKotlin` / `compileJava` tasks; this block configures
// the GraalVM Native Build Tools plugin (already applied at the top of
// this file) to produce `libtpipe-abi.so`.
//
// We register a *separate* binary named `tpipeAbi` rather than reusing
// the default `main` binary, because `main` inherits the `application`
// plugin's mainClass (`com.TTT.ApplicationKt`) and we don't want a main
// entry point for a shared library — the C side enters via @CEntryPoint
// methods. The `tpipeAbi` binary has no mainClass, just the shared-library
// config.
//
// The Gradle plugin handles the JVM env wiring, reachability metadata
// collection, and (with `collectReachabilityMetadata`) runs the JVM with
// the GraalVM tracing agent to capture reflection/serialization config
// that we commit alongside the source. See `Abi/specs/graalvm-abi-reflection.md`
// for the rationale and the workflow.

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
    // The generated bootstrap is a filtered copy of this source file. Track
    // it explicitly so newly added @CEntryPoint methods cannot be omitted by
    // Gradle's up-to-date checks.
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
            // MetadataBank and its page mutexes are guarded by MEMORY in the
            // source bootstrap, so they belong to the independently selectable
            // memory group. Assigning them to the fallback "pipe" group kept
            // them exported in memory-excluded builds (with the primary guard
            // rewritten from MEMORY to PIPE) and pruned them from memory-only
            // builds, contradicting the feature-toggle contract.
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
        // The single predicate that decides whether an entrypoint exists in the
        // current build. Both the capability manifest and the physical pruning
        // below must use it: pruning on [symbolGroup] alone exported
        // entrypoints whose owning group was present while a required group was
        // not, so those symbols stayed in the shared library yet were missing
        // from [TpipeAbiSymbols.ENABLED_SYMBOLS] and could not be discovered
        // through TPipe_getCapabilities.
        fun isSymbolEnabled(requirements: Set<String>): Boolean = requirements.all { it in groups }
        val misGroupedSymbols = exportedSymbols.filter { symbolGroup(it) !in symbolRequirements(it) }
        check(misGroupedSymbols.isEmpty()) {
            "Every exported entrypoint must require the feature group that owns it, so that the group " +
                "assignment, the pruning predicate, and the capability manifest cannot drift apart; " +
                "these entrypoints require another group only: " +
                misGroupedSymbols.joinToString(", ")
        }
        val memoryOwnedSymbols = exportedSymbols.filter {
            it.startsWith("TPipe_ContextAccess") || it.startsWith("TPipe_ContextBank") ||
                it.startsWith("TPipe_ContextLock") || it.startsWith("TPipe_LocalContextPersistence_") ||
                it.startsWith("TPipe_ContextPersistenceRegistry_") ||
                it.startsWith("TPipe_MetadataBank") || it.startsWith("TPipe_SecureMemoryIntrospectionTools")
        }
        check(memoryOwnedSymbols.isNotEmpty() && memoryOwnedSymbols.all { symbolGroup(it) == "memory" }) {
            "ContextAccess, ContextBank, ContextLock, LocalContextPersistence, ContextPersistenceRegistry, MetadataBank, and SecureMemoryIntrospectionTools entrypoints must remain in the independently selectable memory feature group"
        }
        // Derive the memory-owned set from the source guards themselves so a
        // newly added MEMORY-guarded entrypoint cannot silently fall through
        // to the "pipe" fallback branch the way MetadataBank did. The primary
        // guard is the first `if (!TpipeAbiFeatures.X)` after the entrypoint's
        // Java signature.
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
            "Every MEMORY-guarded entrypoint must stay in the independently selectable memory feature group; " +
                "these resolve to another group: " +
                memoryGuardedSymbols.filterNot { symbolGroup(it) == "memory" }.joinToString(", ")
        }
        val symbolRequirementSets = exportedSymbols.map(::symbolRequirements)
        val enabledSymbolLiterals = exportedSymbols.zip(symbolRequirementSets)
            .filter { (_, requirements) -> isSymbolEnabled(requirements) }
            .joinToString(",\n") { (symbol, _) -> "        \"$symbol\"" }
        val annotationPattern = Regex("@CEntryPoint\\s*\\(\\s*name\\s*=\\s*\\\"(TPipe_[^\\\"]+)\\\"")

        // Excluded entrypoints must not remain as native-image-reachable Java
        // method bodies. Removing only their annotations preserves the public
        // source declaration but leaves every excluded provider/container body
        // in the generated native bootstrap, which defeats feature selection's
        // hosted-memory purpose and can pull unrelated implementation graphs
        // into a focused image. The source bootstrap remains untouched; this
        // pruning applies only to the generated compile input.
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

        // Prune with the exact predicate that builds the capability manifest so
        // the two cannot disagree: a symbol survives only when every group it
        // requires is enabled, which is precisely when its name is advertised.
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
        // The primary feature guard is emitted as the conjunction of the groups
        // the entrypoint requires, which is the same predicate that decided
        // pruning and that builds the capability manifest. Deriving it from
        // [symbolGroup] alone dropped a required group whose name appeared first
        // in the source guard, so TPipe_CodexConfig_getManifoldMemoryHandle was
        // emitted gated on MANIFOLD twice and its own guard could reject a
        // symbol the manifest advertised.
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
                // Each entrypoint has one primary feature guard immediately
                // after its Java signature. Rewrite that guard to the groups
                // the exported symbol requires while preserving secondary
                // requirements such as CALLBACKS or PCP. Keeping the rewrite
                // local to the annotation/signature avoids brace-count drift
                // across methods containing strings, comments, or lambdas.
                if (pendingSymbol != null && !signatureInProgress &&
                    originalLine.trimStart().startsWith("public static")) {
                    signatureInProgress = !originalLine.contains("{")
                    rewritePrimaryGuard = originalLine.contains("{")
                    if (rewritePrimaryGuard && originalLine.contains("if (!TpipeAbiFeatures.")) {
                        line = guardWithRequirements(pendingSymbol!!, line)
                        rewritePrimaryGuard = false
                    }
                    if (!signatureInProgress && !originalLine.contains("if (!TpipeAbiFeatures.")) {
                        // The next non-blank line is the first body line.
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
tasks.named("sourcesJar") {
    dependsOn(generateTpipeAbiBootstrap)
}

// Use the GraalVM Gradle plugin's default `main` binary with sharedLibrary
// = true. The default binary inherits the `application` plugin's classpath
// (which IS the project's main source set) and mainClass
// (`com.TTT.ApplicationKt`), so the plugin's main-entry-point check passes
// and the classpath is correctly populated.
providers.gradleProperty("tpipeAbi.outputBaseName").orNull?.let { tpipeAbi.outputBaseName = it }
graalvmNative {
    binaries.named("main") {
        sharedLibrary = true
        imageName = tpipeAbi.outputBaseName
        // mainClass stays as com.TTT.ApplicationKt (from the application plugin).
        // The Java `main()` method runs, but the C side enters via @CEntryPoint.
    }
}

val tpipeAbiPropertyOutputDir = providers.gradleProperty("tpipeAbi.outputDirectory")
    .map { file(it) }
    .orNull
val tpipeAbiOutputDir = tpipeAbi.outputDirectory
    ?: tpipeAbiPropertyOutputDir
    ?: layout.buildDirectory.dir("native-image").get().asFile

// Prints the runtime classpath for the shared library build, used by
// external scripts (e.g. `build-abi.sh`) that shell out to native-image
// directly when the Gradle plugin is bypassed.
val printTpipeAbiClasspath by tasks.registering {
    val cp = configurations.runtimeClasspath
    description = "Prints the runtime classpath used for the native-image build."
    group = "tpipeAbi"
    doLast {
        val sep = File.pathSeparator
        println(cp.get().joinToString(sep) { it.absolutePath })
    }
}

// Wraps the plugin's `collectReachabilityMetadata` task so
// `./gradlew tpipeAbiReachabilityMetadata` works as a single command.
// The plugin emits configs into `build/native-reachability-metadata/`;
// we run a SECOND agent pass over our test suite (which exercises the
// NativeBridge + DummyPipe + Pipeline paths) to capture reflection/
// serialization usage that's specific to TPipe.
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
        val testClasses_filter = "com.TTT.Native.NativeBridgeTest"
        println("[tpipeAbiReachabilityMetadata] running agent over $testClasses_filter with output -> ${outDir.absolutePath}")
        val cmd = listOf("java", agentArg, "-cp", cp, "org.junit.platform.console.ConsoleLauncher", "--select-class", testClasses_filter)
        val process = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().forEachLine { println("[agent] $it") }
        val exit = process.waitFor()
        println("[tpipeAbiReachabilityMetadata] agent run finished with exit=$exit")
        println("[tpipeAbiReachabilityMetadata] review: ls -la ${outDir.absolutePath}")
        println("[tpipeAbiReachabilityMetadata] then: cp -r ${outDir.absolutePath}/META-INF/* src/main/resources/META-INF/")
    }
}

// Builds `libtpipe-abi.so` by invoking `native-image` directly. We bypass
// the GraalVM Gradle plugin's binary DSL (see the comment block above) and
// construct the command line manually so the argument order is correct:
//
//   native-image --shared --no-fallback -H:+UnlockExperimentalVMOptions \
//       -H:Name=libtpipe-abi \
//       -H:Path=build/native-image \
//       -cp <classpath>
//
// Shared-library mode discovers the @CEntryPoint declarations directly;
// setting `-H:Class` would incorrectly require a Java main(String[]) method
// on the bootstrap class. The `publishAs = CEntryPoint.Publish.SymbolOnly`
// annotation on each entry point exports the method as a C symbol.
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
    dependsOn("compileKotlin", "compileJava", "jar", "processResources", "TPipe-Bedrock:jar", "TPipe-Ollama:jar", "TPipe-OpenRouter:jar", "TPipe-GenericOpenAI:jar", "TPipe-Codex:jar", "TPipe-AgentCore:jar", "TPipe-MCP:classes", "TPipe-Defaults:jar", "TPipe-TraceServer:jar", "TPipe-Tuner:jar")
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
        // GraalVM bundles reflection/serialization configs for jline in
        // $JAVA_HOME/lib/graalvm/*.jar. Without these on the classpath, the
        // build errors out with "Could not find reflection configuration
        // resource ..." for jline. We add the GraalVM lib jars so the configs
        // are found.
        val graalvmLib = System.getenv("JAVA_HOME")?.let { File(it, "lib/graalvm") }
        val graalvmLibEntries = if (graalvmLib != null && graalvmLib.exists()) {
            graalvmLib.listFiles { f -> f.extension == "jar" }?.map { it.absolutePath } ?: emptyList()
        } else emptyList()
        // Also include processed resources so META-INF/native-image/* configs
        // (e.g. com.TTT/TPipe/1.0.0/reachability-metadata.json + jline stubs)
        // are visible to native-image. The TPipe project's own jar is NOT on
        // the runtime classpath so we cannot rely on it.
        val resourcesDir = layout.buildDirectory.dir("resources/main").get().asFile
        val selectedFeatureGroups = configuredTpipeAbiGroups()
        val nativeImageResourcesDir = if (selectedFeatureGroups.containsAll(tpipeAbiFeatureGroups)) {
            // Keep the default all-feature image on the exact original metadata resource path.
            resourcesDir
        } else {
            // The checked-in TPipe reachability metadata is intentionally complete for the default JVM/native
            // surface. Stage a Native-Image-only filtered copy for partial feature builds so disabled provider,
            // container, and bridge methods are not made reachable by unconditional reflection metadata.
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
        // TPipe-MCP's `jar` task intentionally produces a 94 MiB all-jar. It
        // embeds the root TPipe classes and every transitive dependency, all
        // of which are already present independently in this native-image
        // classpath. Feeding that fat jar as well duplicates the class graph
        // and increases analysis memory without adding ABI capability. Use
        // MCP's compiled classes/resources and retain the declared runtime
        // configuration's transitive MCP dependencies instead.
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
            .map { file(it).absoluteFile }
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
                it.name == "TPipe-MCP-1.0.0-all.jar" ||
                    it.name == "TPipe-1.0.0.jar"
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
        // Note: order matters. The `-cp` argument and its value must be
        // consecutive tokens; native-image's argument parser is whitespace-
        // sensitive. We pass them as separate list entries joined by spaces.
        // The `-J` prefix is the documented way to forward JVM args to the
        // native-image embedded JVM. JAVA_OPTS env-var is unreliable in
        // some native-image launcher versions, so we use -J explicitly.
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
                // Java 24 module access — must be set on the JVM that runs
                // native-image. The native-image launcher is a C binary that
                // reads the NATIVE_IMAGE_OPTIONS env var and forwards it as
                // JVM args. JAVA_OPTS is read by the launcher too, but
                // NATIVE_IMAGE_OPTIONS is the documented channel in GraalVM 24.
                val nativeImageHeap = System.getenv("TPIPE_NATIVE_IMAGE_HEAP") ?: "8g"
                val nativeImageProcessors = System.getenv("TPIPE_NATIVE_IMAGE_PROCESSORS") ?: "1"
                val nativeImageGcOptions = if (nativeImageGc == "Serial") {
                    // GraalVM CE's native-image launcher selects Parallel GC for
                    // its hosted builder on this JDK. Disable that selection
                    // before enabling Serial; enabling Serial alone produces
                    // "Multiple garbage collectors selected".
                    listOf("-J-XX:-UseParallelGC", "-J-XX:+UseSerialGC")
                } else {
                    listOf("-J-XX:+UseParallelGC")
                }
                p.environment()["NATIVE_IMAGE_OPTIONS"] = listOf(
                    // Limit native-image JVM heap to the proven 8GB full-image
                    // configuration. The complete provider/classpath image
                    // reaches late analysis with 6GB and can OOM; one worker
                    // keeps peak native-image memory predictable on the host.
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
                    // Ktor 3.x: InterestSuspensionsMap uses AtomicReferenceFieldUpdater
                    // on private fields in its static init. Java 17+ requires these
                    // add-opens for the ktor.network.selector package.
                    "--add-opens=io.ktor.network.selector/io.ktor.network.selector=ALL-UNNAMED",
                    "--add-exports=io.ktor.network.selector/io.ktor.network.selector=ALL-UNNAMED",
                    "--add-opens=io.ktor.network.selector/jdk.internal.misc=ALL-UNNAMED",
                    // Logback classes need build-time init for native-image
                    // to accept them being stored in the image heap. We pass
                    // the package name `ch.qos.logback` (which the GraalVM
                    // docs say initializes all classes in that package and
                    // superclasses). We also include `org.slf4j` (the slf4j
                    // bridge) and `org.xml.sax.helpers` (logback's joran
                    // event builder stores SaxEvent.locator = LocatorImpl in
                    // the image heap).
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
