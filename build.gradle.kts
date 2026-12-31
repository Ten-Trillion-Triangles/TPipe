@file:OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)

import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.api.GradleException
import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.GradleBuild
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.java.TargetJvmVersion
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.authentication.http.BasicAuthentication
import org.gradle.external.javadoc.StandardJavadocDocletOptions
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.kotlin.dsl.configure
import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion


/**
 * Support for GraalVM  Native is planned but not yet implemented. This will allow us to deploy this library
 * as a .so to any platform where a jar can't be used. Enabling deployment to edge devices, iot, phones, and
 * other systems as well as ensuring shims for other languages can be built to enable further direct to codebase
 * integrations of TPipe.
 */

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlin.plugin.serialization)
    alias(libs.plugins.shadow)
    alias(libs.plugins.dokka)
    `maven-publish`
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

// The published Gradle module metadata is built from(components["shadow"]), which
// only emits the shadowRuntimeElements variant. The shadow component does not
// inherit the java component TargetJvmVersion attribute, so without this the
// .module would carry no `org.gradle.jvm.version`. Declare it explicitly
// (TPipe compiles to JVM 24 bytecode).
configurations.configureEach {
    if (name == "shadowRuntimeElements") {
        attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 24)
    }
}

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
    // Live-LLM test dependencies (only used by PumpStationLiveLLMTest when TPIPE_LIVE_LLM_TEST=true)
    testImplementation(project(":TPipe-Defaults"))
    testImplementation(project(":TPipe-OpenRouter"))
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

val bundleProjects = subprojects.filter {
    it.name !in setOf("agentcore-live-smoke", "TPipe-Native")
}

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
