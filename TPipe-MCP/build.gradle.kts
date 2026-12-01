import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(24))
    }
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation { }

    jvmToolchain(24)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_24)
    }
}

application {
    mainClass = "com.TTT.MCP.Bridge.McpBridgeMain"
}

group = "com.TTT"
version = "1.0.0"

repositories {
    mavenCentral()
}

dependencies {
    implementation(project(":"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("io.modelcontextprotocol:kotlin-sdk:0.11.1")
    implementation("io.ktor:ktor-server-cio:3.3.3")
    implementation("io.ktor:ktor-server-auth:3.3.3")
    implementation("io.ktor:ktor-client-cio:3.3.3")

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.3.21")
    testImplementation("io.ktor:ktor-client-mock:3.3.3")
}

// Ensure proper source set configuration
sourceSets {
    main {
        kotlin.srcDirs("src/main/kotlin")
        resources.srcDirs("src/main/resources")
    }
    test {
        kotlin.srcDirs("src/test/kotlin")
    }
}

tasks.test {
    jvmArgs(
        "--add-opens=java.base/java.lang=ALL-UNNAMED",
        "--add-opens=java.base/java.util=ALL-UNNAMED",
        "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
        "--add-opens=java.base/java.io=ALL-UNNAMED"
    )
}
tasks.processResources {
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
}

// Create standalone uber-jar using standard Gradle Zip API
// NOTE: Excludes Netty jars because TPipe bundles Netty 4.1.x which conflicts with
// Armeria 1.38.0's Netty 4.2.x requirement in server-extend.
tasks.named<Jar>("jar") {
    archiveClassifier.set("all")
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    // Embedded module descriptors make Kotlin K2 treat the fat JAR as a
    // malformed module path and can misattribute standard-library packages.
    exclude("module-info.class")
    exclude("META-INF/versions/**/module-info.class")
    // The production TPipe backend does not use the legacy JSR adapter. Keep
    // the MCP fat JAR free of its provider classes and service bridge too.
    exclude("kotlin/script/experimental/jvmhost/jsr223/**")
    exclude("org/jetbrains/kotlin/cli/common/repl/*Jsr223*")
    manifest {
        attributes["Main-Class"] = "com.TTT.MCP.Bridge.McpBridgeMain"
    }
    from({
        configurations.runtimeClasspath.get().files
            .filter { it.exists() && !it.name.startsWith("TPipe-MCP-") }
            .filter { !it.name.startsWith("TPipe-Codex-") }
            .filter { !it.name.startsWith("netty-") && !it.name.contains("netty-") }
            .map { if (it.isDirectory) it else zipTree(it) }
    })
    // Exclude META-INF/native-image/* for transitive deps — these reference
    // modules (org.graalvm.collections etc.) that the fat jar doesn't have
    // a module-info.class for, which breaks native-image when it tries to
    // process the jar. The TPipe project's own native-image metadata lives
    // in the TPipe jar (separate from this fat jar), so we don't need
    // these transitives.
    exclude("META-INF/native-image/**")
    // Exclude the GraalVM native-image / SDK classes — they are build-time
    // dependencies that get accidentally bundled into the fat jar. Including
    // them breaks native-image because it thinks we're trying to override
    // the image builder's own classes.
    exclude("org/graalvm/nativeimage/**")
    exclude("org/graalvm/sdk/**")
    exclude("org/graalvm/polyglot/**")
    exclude("org/graalvm/collections/**")
    exclude("org/graalvm/word/**")
    exclude("com/oracle/svm/**")
    exclude("com/oracle/graal/**")
    exclude("jdk/graal/compiler/**")
    exclude("jdk/internal/vm/compiler/**")
}

// Declare explicit dependencies on the other module jars so the fat jar
// task's configuration doesn't trigger Gradle's "implicit dependency"
// validation error.
tasks.named<Jar>("jar") {
    mustRunAfter(
        ":TPipe-Bedrock:jar",
        ":TPipe-Ollama:jar",
        ":TPipe-OpenRouter:jar",
        ":TPipe-GenericOpenAI:jar",
        ":TPipe-Codex:jar",
        ":TPipe-Defaults:jar",
        ":TPipe-TraceServer:jar",
        ":TPipe-Tuner:jar"
    )
}
