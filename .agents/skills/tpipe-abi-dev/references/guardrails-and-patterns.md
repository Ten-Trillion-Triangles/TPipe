# ABI Guardrails, Architectural Patterns & Lessons Learned

## 1. Zero-Regression JVM Compatibility Rules

1. **Zero `.api` removals:** Every existing module (`api/TPipe.api` and `TPipe-*/api/*.api`) must pass `checkLegacyAbi` and `Abi/scripts/compare_kotlin_api.py` with **0 removed public signatures**.
2. **Compatibility overloads MUST be `DeprecationLevel.HIDDEN`:**
   - Whenever a data class gains a property and requires a legacy JVM constructor or `copy(...)` bridge, annotate it:
     ```kotlin
     @Deprecated("Binary compatibility bridge", level = DeprecationLevel.HIDDEN)
     ```
   - **Never** leave a compatibility `constructor(...)` or `copy(...)` un-deprecated or at default `DeprecationLevel.WARNING`. In Kotlin, fewer-parameter overloads with defaults win overload resolution over the primary `copy(...)`, causing deprecation warnings (breaking `-Werror` builds) or silently calling the wrong overload!
   - **Always forward every newer field** (e.g., `serviceTier = this.serviceTier`, `pipeRole = this.pipeRole`, `loreBookTokenAccounting = this.loreBookTokenAccounting`) inside every compatibility `copy(...)` bridge.
   - If a legacy default constructor descriptor `<init>(..., int, DefaultConstructorMarker)` is required, give the compat constructor parameter its default value so `kotlinc` emits the synthetic `$default` constructor.
3. **No unwired / dead public JVM fields:** Never add a public `var` or setter to a core/provider JVM class (e.g., `OpenRouterPipe.setModalities`, `P2PRegistry.factory`, `PumpStation.truncationSettings`) unless it is genuinely wired into that class's runtime behavior. If state is only needed by the native shim, store it inside `:TPipe-Native`.
4. **Never drop `main` behavior during merge conflicts:**
   - Preserve `customJudgeSystemPrompt ?:`, `customDispatchSystemPrompt ?:`, `customGoalSystemPrompt ?:` in `PumpStationLoop.refreshPipelinesPrompts()`.
   - Preserve `PathObject.abortRecursive()` (note: deleting it silently falls back to `P2PInterface.abortRecursive()`'s no-op default without failing `checkLegacyAbi`!).
   - Preserve direct `catch(e: ContextAccessDeniedException)` (never replace with brittle `javaClass.name ==` string checks).
   - Preserve Anthropic/OpenAI SSE token accounting and termination semantics in `GenericOpenAIPipe.kt`.
   - Preserve `template.messageFunction` copying in `constructPipeFromTemplateWithClass`.
   - Never re-introduce dead legacy fields (`backgroundEventQueue`, `drainBackgroundEventQueue`) that `main` removed.

## 2. Native Isolation & Publishing Boundary

- Keep all GraalVM `@CEntryPoint`, `org.graalvm.*` imports, `NativeBridge.kt`, `TPipeBootstrap.java`, `TpipeAbiFeature.kt`, and `META-INF/native-image/` reachability metadata inside `:TPipe-Native` (when using the modular layout).
- Ensure `:TPipe-Native` stays excluded from root `bundleProjects`, shadow JAR, sources JAR, Dokka, and Maven POM (`:aggregateDependencyBoundaryCheck` must pass with 0 GraalVM dependencies in the published POM).
- In `TPipe-MCP/build.gradle.kts`, keep fat-JAR exclusions for `META-INF/native-image/**` and `org/graalvm/**` / `com/oracle/svm/**` intact so the MCP fat JAR never conflicts with `native-image`.
- Remember that `startup` locks root `build.gradle.kts` via `.gitattributes` `merge=ours`; keep root `build.gradle.kts` edits minimal and explicitly documented.

## 3. C-Wrapper vs TPipe-Internal Split

- **C-side / Callback bridge owns:** C function-pointer bindings, host user-data pointers, callback lifetime tokens (`CallbackRegistry` / `NativeCallbackDispatcher`), C output-buffer sizing/staging, and C error-code / thread-local last-error retrieval.
- **TPipe/Kotlin owns:** All orchestration, context/memory, token budgeting, P2P routing, PCP dispatch, provider HTTP/streaming, and tracing. The bridge unwraps opaque handles from `HandleRegistry` and delegates directly to Kotlin methods—never re-implementing TPipe behavior in C or duplicating business logic in `NativeBridge.kt`.
- **Keep locked C ABI names stable:** Never rename existing exported `TPipe_*` symbols or locked bridge method names referenced by `TPipeBootstrap.java` / `TPipe-Native.api`.

## 4. GraalVM Reflection & Closed-World Native Parity

- **Identify every reflection site:** Search for `::class`, `memberProperties`, `declaredFields`, `declaredConstructors`, `Class.forName`, `java.lang.reflect`, `annotations`, and generic `deserialize<T>()` / `serialize()` calls.
- **Register deterministically:** Add compile-time registrations in `TpipeAbiReflectionRegistrationFeature.java` (including runtime annotations like `kotlinx.serialization.Transient` and `kotlin.jvm.Transient` when inspected by `StateHasher` or `Util.kt`) and update `META-INF/native-image/` reachability metadata when tracing discovers new reflective targets.
- **Closed-world serialization:** Where generic RPC helpers hide nested `@Serializable` types from static analysis, retain explicit `.serializer()` references so `native-image` does not prune them.
- **Native lifecycle cleanliness:** Native shutdown must cleanly stop ABI-owned Ktor servers, `CodexAuthManager` / `GenericOpenAIPipe` HTTP clients, `P2PRegistry` refresh executors, and `PipeTimeoutManager` timers without disrupting ordinary JVM-owned instances.

## 5. TTT Kotlin Formatting & Style

Follow `CLAUDE.md` / `AGENTS.md` on all newly written or modified Kotlin lines:
- **Newline brace** for parenthesized constructs (`if(x)`, `else if(x)`, `for(...)`, `while(...)`, `when(x)`, `catch(...)`, `fun`, `constructor`) and `else`, `class`, `interface`, named `object`.
- **Inline brace** for unparenthesized constructs (`init {`, `companion object {`, `try {`, `finally {`, subjectless `when {`, getters/setters) and lambdas/DSL blocks/anonymous `object : ... {`.
- **Blank line after closing brace `}`:** Always leave one blank line after a `}` before the next keyword, instruction, function call, or statement (e.g., `}\n\nelse\n{\n...}`).
- **No space** between control-flow keywords and `(` (`if(x)`, `when(v)`).
- **KDoc required** on all new public classes, functions, and complex private helpers.
- **camelCase** for Kotlin identifiers (`UPPER_SNAKE_CASE` for constants); keep locked ABI bridge names untouched.
