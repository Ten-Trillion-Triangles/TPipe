import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.gradle.api.GradleException
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.authentication.http.BasicAuthentication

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
    alias(libs.plugins.graalvm.native)
    `maven-publish`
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
    implementation(kotlin("scripting-jsr223"))
    implementation(kotlin("scripting-jvm-host"))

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
}

// =====================================================================
// CodeArtifact publishing — overrides internal group/version for the
// published artifact. Internal `com.TTT:1.0.0` stays for inter-module
// resolution. Consumer-facing published coord is `com.github.ten-trillion-triangles:TPipe:<version>`.
// =====================================================================

publishing {
    publications {
        create<MavenPublication>("maven") {
            groupId = "com.github.ten-trillion-triangles"
            artifactId = "TPipe"
            version = (project.findProperty("publishVersion") as String?) ?: project.version.toString()
            pom {
                name.set("TPipe (Community)")
                description.set("TPipe - Agent Operating Environment for LLM orchestration - Community/AGPL tier")
            }
            from(components["java"])
            artifact(tasks.named("licenseJar"))
            artifact(tasks.named("javadocJar"))
        }
    }
    repositories {
        maven {
            name = "CodeArtifact"
            val repoUrl = (project.findProperty("codeArtifactRepoUrl") as String?)
                ?: "https://tpipe-521369004927.d.codeartifact.us-east-1.amazonaws.com/maven/tpipe-community-maven/"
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

// Use the GraalVM Gradle plugin's default `main` binary with sharedLibrary
// = true. The default binary inherits the `application` plugin's classpath
// (which IS the project's main source set) and mainClass
// (`com.TTT.ApplicationKt`), so the plugin's main-entry-point check passes
// and the classpath is correctly populated.
graalvmNative {
    binaries.named("main") {
        sharedLibrary = true
        imageName = "tpipe-abi"
        // mainClass stays as com.TTT.ApplicationKt (from the application plugin).
        // The Java `main()` method runs, but the C side enters via @CEntryPoint.
    }
}

val tpipeAbiOutputDir = layout.buildDirectory.dir("native-image").get().asFile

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
//       -H:Class=com.TTT.Native.TPipeBootstrap \
//       -cp <classpath>
//
// The `-H:Class=...` flag tells native-image to use this class for
// @CEntryPoint method discovery without treating it as a main class. The
// `publishAs = CEntryPoint.Publish.SymbolOnly` annotation on each entry
// point then exports the method as a C symbol.
val tpipeAbiSharedLibrary by tasks.registering {
    group = "tpipeAbi"
    description = "Builds libtpipe-abi.so by invoking native-image directly. The C-side host links against this."
    dependsOn("compileKotlin", "compileJava", "jar", "processResources", "TPipe-Bedrock:jar", "TPipe-Ollama:jar", "TPipe-OpenRouter:jar", "TPipe-GenericOpenAI:jar", "TPipe-MCP:jar", "TPipe-Defaults:jar", "TPipe-TraceServer:jar", "TPipe-Tuner:jar")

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
        val cp = listOf(mainClasses.get().asFile, javaClasses.get().asFile, resourcesDir) +
            classpathProvider.get().map { it.absolutePath } +
            graalvmLibEntries
        val classpath = cp.joinToString(sep)
        // Note: order matters. The `-cp` argument and its value must be
        // consecutive tokens; native-image's argument parser is whitespace-
        // sensitive. We pass them as separate list entries joined by spaces.
        // The `-J` prefix is the documented way to forward JVM args to the
        // native-image embedded JVM. JAVA_OPTS env-var is unreliable in
        // some native-image launcher versions, so we use -J explicitly.
        val command = listOf(
            "native-image",
            "--shared",
            "--no-fallback",
            "-H:+UnlockExperimentalVMOptions",
            "-H:+ForeignAPISupport",
            "--features=com.TTT.Native.TpipeAbiForeignRegistrationFeature",
            "-H:Name=libtpipe-abi",
            "-H:Path=${outputDir.absolutePath}",
            "-cp", classpath
        )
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
                p.environment()["NATIVE_IMAGE_OPTIONS"] = listOf(
                    // Limit native-image JVM heap to 4GB to prevent OOM on
                    // 62GB systems. Default is 80% of system RAM (~50GB),
                    // which causes the system OOM killer to terminate
                    // native-image mid-build at the inlining stage under
                    // typical system load (kotlin-language-server x3 +
                    // HermesDesktop + IDE consume ~30GB of the 62GB
                    // system). 4GB heap + 2 threads keeps the build
                    // process under 5GB total, leaving headroom for the
                    // system to function.
                    "-J-Xmx8g",
                    "-J-XX:ActiveProcessorCount=2",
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
        val soPath = outputDir.resolve("libtpipe-abi.so")
        println("[tpipeAbiSharedLibrary] produced: ${soPath.absolutePath}")
    }
}
