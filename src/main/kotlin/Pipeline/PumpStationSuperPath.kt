package com.TTT.Pipeline

import com.TTT.Context.ConverseHistory
import com.TTT.P2P.KillSwitch
import com.TTT.Pipe.MultimodalContent
import com.TTT.Util.extractJson
import com.TTT.Util.serialize
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive

//============================================== Group S: SuperPath ============================================================

/**
 * Result of evaluating whether a contained path inside a [SuperPath] is currently usable.
 *
 * @property visible True when the contained path may be listed, described, sniffed, and invoked.
 * @property reason Optional human-readable reason surfaced to the LLM when [visible] is false
 *           (ignored in LLM-facing text when [SuperPath.stealthHiddenPaths] is true).
 */
data class SuperPathVisibilityDecision(
    val visible: Boolean,
    val reason: String? = null
)
{
    companion object
    {
        val ALLOW = SuperPathVisibilityDecision(visible = true)

        /** Returns a denial decision with an optional explanation for the LLM. */
        fun deny(reason: String? = null): SuperPathVisibilityDecision =
            SuperPathVisibilityDecision(visible = false, reason = reason)
    }
}

/**
 * Non-sticky predicate evaluated dynamically to determine whether a contained path inside a
 * [SuperPath] is currently available.
 */
typealias SuperPathAvailabilityPredicate = (PumpStationTaskState, MutableMap<String, Any>) -> Boolean

/**
 * Snapshot of a visibility change detected between dispatch turns for a [SuperPath].
 */
internal data class SuperPathVisibilityDiff(
    val visiblePathNames: List<String>,
    val hiddenPathNames: List<String>,
    val newlyShown: List<String>,
    val newlyHidden: List<String>
)

/**
 * A bundle of contained [PathObject]s exposed to the dispatch agent as a single dispatchable
 * path — the "connector of paths." Where a normal [PathObject] is one named action, a
 * [SuperPath] is a container that houses many and lets the dispatch LLM learn what's inside
 * on demand, then route into a specific inner path "like normal."
 *
 * ## Why
 *
 * [com.TTT.Pipeline.PumpStation]'s reserve/reveal system hides paths at the cost of *breaking
 * the dispatch prompt cache* every time the visible menu changes. A [SuperPath] is the
 * counterpart: it keeps exactly **one** stable line in the menu (its own protocol schema), so
 * prompt caching survives, and defers the per-inner-path knowledge to 1–2 LLM query turns
 * whose answers persist in the conversation history. The trade is a small temporary lookup
 * cost in exchange for a stable, cache-friendly menu.
 *
 * ## Query protocol
 *
 * The dispatch agent queries a [SuperPath] with one of three envelope ops (documented in the
 * auto-generated [pathSchema]):
 *
 * | op        | extra fields | effect                                                        |
 *|-----------|--------------|---------------------------------------------------------------|
 *| `list`    | —            | reply with the names + descriptions of every contained path   |
 *| `describe`| `pathName`   | reply with the [PathDescriptionData] the agent would see in its own system prompt |
 *| `invoke`  | `pathName`, `args` | route into that inner path and run its normal execution stack |
 *
 * When the input carries no valid envelope op, the [SuperPath] falls back to **schema
 * sniffing**: it parses the input JSON and matches it against each contained path's required
 * top-level keys. A unique match is invoked with the whole candidate as its input; multiple
 * matches produce a disambiguation reply; zero matches fall back to the listing reply.
 *
 * ## Execution
 *
 * The [SuperPath]'s routing **is** its execution function. [PathObject]'s mechanism-priority
 * stack picks up that execution function, so a [SuperPath] needs no separate
 * [com.TTT.Pipeline.PathObject.executeLocal] override for the station-driven case. Contained
 * paths are **never** individually registered on the station — that is the whole point.
 *
 * An invoked inner path's loop-control flags ([MultimodalContent.passPipeline],
 * [MultimodalContent.terminatePipeline], [MultimodalContent.interuptPipeline]) are carried on
 * the returned content unchanged, so exit mechanics behave exactly as they do for a directly
 * dispatched path.
 *
 * ## Cost and kill switch
 *
 * Because contained paths are not members of the station's [com.TTT.Pipeline.PumpStation.pathList],
 * per-inner-path kill switches are **not** individually enforced by the harness. The
 * [SuperPath]'s own [killSwitch] and the station-level checks cover cost. Inner-path
 * enforcement is left to the contained path's own agent budgeting.
 */
open class SuperPath(override var killSwitch: KillSwitch? = null) : PathObject(killSwitch)
{

    //================================================= Constants ===============================================================

    /**
     * Companion constants for the query protocol and recursion guard. These are UPPER_SNAKE
     * constants per house style; they define the wire keys the dispatch LLM emits and the
     * depth limit for nested [SuperPath] bundles.
     */
    companion object
    {
        // Envelope op values
        const val OP_LIST = "list"
        const val OP_DESCRIBE = "describe"
        const val OP_INVOKE = "invoke"

        // Resolution op labels used in [SuperPathRouted] events (the three above plus internal branches)
        const val RES_SNIFF = "sniff"
        const val RES_CUSTOM_ROUTER = "customRouter"
        const val RES_DISAMBIGUATE = "disambiguate"
        const val RES_UNKNOWN = "unknown"
        const val RES_DENIED = "denied"

        // Envelope wire keys
        const val SUPER_OP = "op"
        const val SUPER_PATH_NAME = "pathName"
        const val SUPER_ARGS = "args"

        // Recursion guard — max nesting of [SuperPath] containing [SuperPath]. Depth 1 = one SuperPath
        // of plain paths. A depth-5 chain (five SuperPaths nested) is rejected at init time.
        const val MAX_RECURSION_DEPTH = 4
    }

    //================================================= State ===============================================================

    /**
     * The contained [PathObject]s this bundle routes into. Added at build time via
     * [addPath] / [addPaths] / [setContainedPaths] or the DSL's nested `path { }` blocks.
     */
    private val _containedPaths = mutableListOf<PathObject>()

    /**
     * Immutable view of the contained paths. The harness and observers read this; mutation
     * is only permitted through the builder methods before the station inits the path.
     */
    val containedPaths: List<PathObject> get() = _containedPaths.toList()

    /**
     * Developer-supplied override for the `list` / zero-match reply. When null (the default)
     * the reply is auto-generated from the contained paths' names and descriptions, with a
     * hint for how to follow up with `describe` or `invoke`.
     */
    var defaultListingMessage: String? = null

    /**
     * Optional strict router. When set and it returns non-null, its chosen contained path wins
     * over both the envelope ops and schema sniffing. Return null to defer to the built-in
     * resolution. This is the escape hatch for developers who need deterministic control the
     * keyword/sniff heuristics can't provide.
     */
    var customRouter: ((MultimodalContent, PumpStation, ConverseHistory?, String) -> PathObject?)? = null

    /**
     * Normalized lowercase names of contained paths currently hidden via imperative calls
     * ([hidePath], [hidePaths], [setVisiblePaths], or DSL `initiallyHidden`).
     */
    private val _hiddenPaths = mutableSetOf<String>()

    /**
     * Optional per-path reasons supplied to imperative [hidePath] / [setVisiblePaths] calls.
     */
    private val _hiddenReasons = mutableMapOf<String, String>()

    /**
     * Default per-path reasons used when a path is hidden by its predicate or lacks an imperative reason.
     */
    private val _defaultHiddenReasons = mutableMapOf<String, String>()

    /**
     * Per-path dynamic availability predicates, evaluated non-stickily on each visibility check.
     */
    private val _availabilityPredicates = mutableMapOf<String, SuperPathAvailabilityPredicate>()

    /**
     * Normalized lowercase alias -> normalized lowercase canonical contained-path name.
     * Consulted by [findByName] as a fallback after exact contained-path matching so `describe`,
     * `invoke`, and visibility controls accept alternate names without duplicating entries in
     * [resolveProtocolSchema] or `op=list`.
     */
    private val _pathAliases = mutableMapOf<String, String>()

    /**
     * Normalized lowercase names of visible contained paths at the last proactive notice check.
     */
    private var lastNotifiedVisibleNames: Set<String>? = null

    /**
     * Bundle-level access policy evaluated for every contained path on each visibility check.
     * Return [SuperPathVisibilityDecision.ALLOW] to permit or [SuperPathVisibilityDecision.deny]
     * to hide/block the path with an optional reason.
     */
    var accessPolicy: ((PathObject, PumpStation, MutableMap<String, Any>) -> SuperPathVisibilityDecision)? = null

    /**
     * When true, hidden paths are treated identically to unknown paths in LLM-facing replies
     * (never confirming their existence or surfacing hidden reasons), while traces still record
     * [RES_DENIED].
     */
    var stealthHiddenPaths: Boolean = false

    /**
     * When true, [PumpStation] diffs visible inner paths before each dispatch turn and appends a
     * prefix-cache-friendly `ConverseRole.harness` notice to `turnHistory` whenever the visible
     * set changes.
     */
    var notifyOnVisibilityChange: Boolean = false

    /**
     * When true, [resolveProtocolSchema] omits the static `One of: ...` contained-path list and
     * directs the LLM to use `op=list`. Automatically implied when any dynamic visibility rule is
     * configured.
     */
    var omitPathNamesFromSchema: Boolean = false

    /**
     * True when dynamic visibility is active on this [SuperPath], signalling [resolveProtocolSchema]
     * to omit the static path-name list so hidden paths are not leaked and the schema stays static.
     */
    val hasDynamicVisibility: Boolean
        get() = omitPathNamesFromSchema ||
            _hiddenPaths.isNotEmpty() ||
            _availabilityPredicates.isNotEmpty() ||
            accessPolicy != null

    /**
     * The [SuperPath] routes through its own execution function (priority 2 of
     * [com.TTT.Pipeline.PathObject]'s mechanism stack). Setting it here means the subclass
     * has a valid execution mechanism and [com.TTT.Pipeline.PathObject.init]'s "at least one
     * mechanism" check passes with no extra configuration.
     */
    init
    {
        setExecutionFunction { content, station, history, summary ->
            routeInto(content, station, history, summary)
        }
    }

    //================================================= Builder methods ===============================================================

    /**
     * Adds a single contained path to this bundle. Builder-chaining (returns [this]).
     *
     * @param path The contained [PathObject] to route into. Must have at least one execution
     *        mechanism configured, enforced at [init] time.
     * @return This [SuperPath] for chaining.
     */
    fun addPath(path: PathObject): SuperPath
    {
        _containedPaths.add(path)
        return this
    }

    /**
     * Adds a batch of contained paths to this bundle. Builder-chaining (returns [this]).
     *
     * @param paths The contained [PathObject]s to route into.
     * @return This [SuperPath] for chaining.
     */
    fun addPaths(paths: List<PathObject>): SuperPath
    {
        _containedPaths.addAll(paths)
        return this
    }

    /**
     * Replaces the current contained set with the given list. Builder-chaining (returns [this]).
     *
     * @param paths The new complete contained set.
     * @return This [SuperPath] for chaining.
     */
    fun setContainedPaths(paths: List<PathObject>): SuperPath
    {
        _containedPaths.clear()
        _containedPaths.addAll(paths)
        return this
    }

    /**
     * Registers an alternate lookup [alias] for a contained path named [targetPathName].
     * Aliases are resolved case-insensitively by `describe`, `invoke`, and visibility controls,
     * but are omitted from [resolveProtocolSchema] (`One of: ...`) and `op=list`.
     * Blank inputs, self-aliases, and aliases that match an existing canonical contained path
     * are ignored so an alias never shadows a canonical path.
     *
     * @param alias Alternate name that should resolve to [targetPathName].
     * @param targetPathName Canonical [PathObject.pathName] of the target contained path.
     * @return This [SuperPath] for chaining.
     */
    fun registerAlias(alias: String, targetPathName: String): SuperPath
    {
        val aliasKey = normalizeKey(alias)
        val targetKey = normalizeKey(targetPathName)
        if (aliasKey.isEmpty() || targetKey.isEmpty() || aliasKey == targetKey)
        {
            return this
        }

        if (_containedPaths.any { normalizeKey(it.pathName) == aliasKey })
        {
            return this
        }

        _pathAliases[aliasKey] = targetKey
        return this
    }

    /**
     * Registers a collection of lookup [aliases] for a contained path named [targetPathName].
     *
     * @param targetPathName Canonical [PathObject.pathName] of the target contained path.
     * @param aliases Alternate names that should resolve to [targetPathName].
     * @return This [SuperPath] for chaining.
     */
    fun registerAliases(targetPathName: String, aliases: Collection<String>): SuperPath
    {
        for (alias in aliases)
        {
            registerAlias(alias, targetPathName)
        }

        return this
    }

    /**
     * Returns all normalized lowercase aliases currently registered for [targetPathName].
     *
     * @param targetPathName Canonical [PathObject.pathName] (or alias) to inspect.
     * @return Immutable set of normalized aliases targeting the resolved canonical path.
     */
    fun getAliasesFor(targetPathName: String): Set<String>
    {
        val canonicalName = findByName(targetPathName)?.pathName ?: targetPathName
        val targetKey = normalizeKey(canonicalName)
        if (targetKey.isEmpty())
        {
            return emptySet()
        }

        return _pathAliases.entries
            .filter { it.value == targetKey }
            .map { it.key }
            .toSet()
    }

    //================================================= Visibility Controls ===============================================================

    /**
     * Hides a contained path by name (case-insensitive) so it is omitted from `list` and schema
     * sniffing, and denied on `describe` and `invoke`.
     *
     * @param name Contained path name.
     * @param reason Optional explanation surfaced to the LLM on denial (unless [stealthHiddenPaths] is true).
     * @return True if a matching contained path exists, false otherwise.
     */
    fun hidePath(name: String, reason: String? = null): Boolean
    {
        val target = findByName(name) ?: return false
        val key = normalizeKey(target.pathName)
        _hiddenPaths.add(key)
        if (!reason.isNullOrBlank())
        {
            _hiddenReasons[key] = reason
        }
        else
        {
            _hiddenReasons.remove(key)
        }
        return true
    }

    /**
     * Restores a previously hidden contained path by name (case-insensitive). Note that if a
     * per-path predicate or [accessPolicy] still denies the path, it remains unavailable until
     * those predicates also permit it.
     *
     * @param name Contained path name.
     * @return True if a matching contained path exists, false otherwise.
     */
    fun showPath(name: String): Boolean
    {
        val target = findByName(name) ?: return false
        val key = normalizeKey(target.pathName)
        _hiddenPaths.remove(key)
        _hiddenReasons.remove(key)
        return true
    }

    /**
     * Hides all listed contained paths with an optional shared reason. Builder-chaining.
     */
    fun hidePaths(names: Collection<String>, reason: String? = null): SuperPath
    {
        for (name in names)
        {
            hidePath(name, reason)
        }
        return this
    }

    /**
     * Restores all listed contained paths. Builder-chaining.
     */
    fun showPaths(names: Collection<String>): SuperPath
    {
        for (name in names)
        {
            showPath(name)
        }
        return this
    }

    /**
     * Sets the imperative visibility set to exactly [names]: contained paths in [names] are
     * shown, and all other contained paths are hidden with [hiddenReason]. Builder-chaining.
     */
    fun setVisiblePaths(names: Collection<String>, hiddenReason: String? = null): SuperPath
    {
        val wanted = names.map { name ->
            normalizeKey(findByName(name)?.pathName ?: name)
        }.toSet()
        for (p in _containedPaths)
        {
            if (normalizeKey(p.pathName) in wanted)
            {
                showPath(p.pathName)
            }
            else
            {
                hidePath(p.pathName, hiddenReason)
            }
        }
        return this
    }

    /**
     * Registers or clears a non-sticky dynamic availability predicate for a contained path.
     * Builder-chaining.
     */
    fun setPathAvailability(
        name: String,
        reasonWhenHidden: String? = null,
        predicate: SuperPathAvailabilityPredicate?
    ): SuperPath
    {
        val canonicalName = findByName(name)?.pathName ?: name
        val key = normalizeKey(canonicalName)
        if (predicate == null)
        {
            _availabilityPredicates.remove(key)
        }
        else
        {
            _availabilityPredicates[key] = predicate
        }
        if (reasonWhenHidden != null)
        {
            setPathHiddenReason(canonicalName, reasonWhenHidden)
        }
        return this
    }

    /**
     * Sets or clears the default reason surfaced when a contained path is hidden without an
     * imperative or policy-supplied reason. Builder-chaining.
     */
    fun setPathHiddenReason(name: String, reason: String?): SuperPath
    {
        val key = normalizeKey(findByName(name)?.pathName ?: name)
        if (reason.isNullOrBlank())
        {
            _defaultHiddenReasons.remove(key)
        }
        else
        {
            _defaultHiddenReasons[key] = reason
        }
        return this
    }

    /**
     * Sets or clears the bundle-level [accessPolicy]. Builder-chaining.
     */
    fun setAccessPolicy(
        policy: ((PathObject, PumpStation, MutableMap<String, Any>) -> SuperPathVisibilityDecision)?
    ): SuperPath
    {
        accessPolicy = policy
        return this
    }

    /**
     * Convenience wrapper over [setAccessPolicy] using a boolean predicate with an optional
     * shared [reasonWhenHidden]. Builder-chaining.
     */
    fun setVisibilityFilter(
        reasonWhenHidden: String? = null,
        filter: ((PathObject, PumpStationTaskState, MutableMap<String, Any>) -> Boolean)?
    ): SuperPath
    {
        accessPolicy = if (filter == null)
        {
            null
        }
        else
        {
            { path, station, ctx ->
                if (filter.invoke(path, station.getTaskState(), ctx))
                {
                    SuperPathVisibilityDecision.ALLOW
                }
                else
                {
                    SuperPathVisibilityDecision.deny(reasonWhenHidden)
                }
            }
        }
        return this
    }

    /**
     * Returns true when the named contained path is currently visible under imperative state,
     * per-path predicates, and [accessPolicy].
     */
    fun isPathVisible(name: String, station: PumpStation? = null): Boolean
    {
        val target = findByName(name) ?: return false
        val externalContext = station?.externalContextProvider?.invoke() ?: mutableMapOf()
        return evaluateVisibility(target, station, externalContext).visible
    }

    /**
     * Returns all contained paths currently visible under imperative state and predicates.
     */
    fun getVisiblePaths(station: PumpStation? = null): List<PathObject>
    {
        val externalContext = station?.externalContextProvider?.invoke() ?: mutableMapOf()
        return _containedPaths.filter { evaluateVisibility(it, station, externalContext).visible }
    }

    /**
     * Returns all contained paths currently hidden under imperative state or predicates.
     */
    fun getHiddenPaths(station: PumpStation? = null): List<PathObject>
    {
        val externalContext = station?.externalContextProvider?.invoke() ?: mutableMapOf()
        return _containedPaths.filter { !evaluateVisibility(it, station, externalContext).visible }
    }

    /**
     * Records the initial visible set at station init so turn 0 does not emit a spurious diff.
     */
    internal fun seedVisibilityBaseline(station: PumpStation)
    {
        lastNotifiedVisibleNames = getVisiblePaths(station).map { normalizeKey(it.pathName) }.toSet()
    }

    /**
     * Compares the current visible set against [lastNotifiedVisibleNames], returning a diff if
     * the visible set changed since the last check (and updating the baseline).
     */
    internal fun pollVisibilityDiff(station: PumpStation): SuperPathVisibilityDiff?
    {
        val externalContext = station.externalContextProvider?.invoke() ?: mutableMapOf()
        val visible = mutableListOf<PathObject>()
        val hidden = mutableListOf<PathObject>()
        for (p in _containedPaths)
        {
            if (evaluateVisibility(p, station, externalContext).visible)
            {
                visible.add(p)
            }
            else
            {
                hidden.add(p)
            }
        }
        val currentSet = visible.map { normalizeKey(it.pathName) }.toSet()
        val prevSet = lastNotifiedVisibleNames
        if (prevSet == null)
        {
            lastNotifiedVisibleNames = currentSet
            return null
        }
        if (currentSet == prevSet) return null

        lastNotifiedVisibleNames = currentSet
        val newlyShown = visible
            .filter { normalizeKey(it.pathName) !in prevSet }
            .map { it.pathName }
        val newlyHidden = hidden
            .filter { normalizeKey(it.pathName) in prevSet }
            .map { it.pathName }

        return SuperPathVisibilityDiff(
            visiblePathNames = visible.map { it.pathName },
            hiddenPathNames = hidden.map { it.pathName },
            newlyShown = newlyShown,
            newlyHidden = newlyHidden
        )
    }

    /**
     * Evaluates all three visibility layers with AND composition:
     * 1. Imperative `_hiddenPaths`
     * 2. Per-path `_availabilityPredicates`
     * 3. Bundle-level `accessPolicy`
     */
    private fun evaluateVisibility(
        target: PathObject,
        station: PumpStation?,
        externalContext: MutableMap<String, Any>
    ): SuperPathVisibilityDecision
    {
        val key = normalizeKey(target.pathName)
        if (key in _hiddenPaths)
        {
            return SuperPathVisibilityDecision.deny(_hiddenReasons[key] ?: _defaultHiddenReasons[key])
        }
        if (station != null)
        {
            val predicate = _availabilityPredicates[key]
            if (predicate != null && !predicate.invoke(station.getTaskState(), externalContext))
            {
                return SuperPathVisibilityDecision.deny(_defaultHiddenReasons[key])
            }
            val policyDecision = accessPolicy?.invoke(target, station, externalContext)
            if (policyDecision != null && !policyDecision.visible)
            {
                return SuperPathVisibilityDecision.deny(policyDecision.reason ?: _defaultHiddenReasons[key])
            }
        }
        return SuperPathVisibilityDecision.ALLOW
    }

    private fun normalizeKey(name: String): String = name.trim().lowercase()

    //================================================= init ===============================================================

    /**
     * Initializes this [SuperPath], transitioning it from build-time configuration to
     * runtime-ready state. Extends [com.TTT.Pipeline.PathObject.init] with [SuperPath]-specific
     * validation:
     *
     * 1. Fills [pathSchema] with the auto-generated [resolveProtocolSchema] when the developer
     *    left it blank — this is the cache-stable menu line the dispatch agent sees.
     * 2. Requires at least one contained path.
     * 3. Requires the containment tree depth to be within [MAX_RECURSION_DEPTH].
     * 4. Eagerly calls [com.TTT.Pipeline.PathObject.init] on every contained path so a
     *    misconfigured inner path (no execution mechanism, blank name) is a build-time error,
     *    matching the [com.TTT.Pipeline.PathObject] house rule.
     *
     * @return [PathDescriptionData] for this [SuperPath] (with the protocol schema in
     *         [PathDescriptionData.inputSchema]).
     * @throws IllegalArgumentException if no contained paths are set, or a contained path
     *         fails its own init (no execution mechanism / blank name).
     * @throws IllegalStateException if the containment depth exceeds [MAX_RECURSION_DEPTH].
     */
    override suspend fun init(): PathDescriptionData
    {
        if (pathSchema.isBlank())
        {
            pathSchema = resolveProtocolSchema()
        }

        // Base validation: name set + at least one execution mechanism (our executionFunction).
        val base = super.init()

        require(_containedPaths.isNotEmpty())
        {
            "SuperPath.init() failed for path '$pathName': no contained paths. " +
            "Add at least one via addPath / addPaths / setContainedPaths."
        }

        val depth = depthOf(this)
        require(depth <= MAX_RECURSION_DEPTH)
        {
            "SuperPath.init() failed for path '$pathName': containment depth $depth exceeds " +
            "the maximum of $MAX_RECURSION_DEPTH. Flatten the bundle."
        }

        for (p in _containedPaths)
        {
            p.init()
        }

        return base
    }

    //================================================= Resolution ===============================================================

    /**
     * Resolves and routes one [SuperPath] query. This is the body of the [SuperPath]'s
     * execution function, invoked by [com.TTT.Pipeline.PathObject]'s mechanism-priority stack
     * (execution function is priority 2, so PCP functions bound on the [SuperPath] itself take
     * precedence — a rare, intentional case).
     *
     * Resolution order:
     * 1. [customRouter] — if set and non-null, its target wins outright.
     * 2. Envelope op (`list` / `describe` / `invoke`).
     * 3. Schema sniffing against the contained paths' required keys.
     * 4. Zero/unknown → listing reply.
     *
     * Emits a [SuperPathRouted] event on every branch so traces can follow sub-agent traffic
     * that never appears in the dispatch menu.
     *
     * @param content The [MultimodalContent] input to this [SuperPath] (the dispatch agent's
     *        envelope or raw JSON).
     * @param station Reference to the parent [PumpStation] that owns this path.
     * @param history The active [ConverseHistory] at invocation time (may be null).
     * @param summary The turn summary at invocation time.
     * @return The [MultimodalContent] produced by the listing, description, or routed inner
     *         path.
     */
    private suspend fun routeInto(
        content: MultimodalContent,
        station: PumpStation,
        history: ConverseHistory?,
        summary: String
    ): MultimodalContent
    {
        val externalContext = station.externalContextProvider?.invoke() ?: mutableMapOf()
        fun currentVisiblePaths(): List<PathObject> =
            _containedPaths.filter { evaluateVisibility(it, station, externalContext).visible }

        // 1. Strict custom router wins over everything (still subject to visibility gates).
        val customTarget = customRouter?.invoke(content, station, history, summary)
        if (customTarget != null)
        {
            val decision = evaluateVisibility(customTarget, station, externalContext)
            if (!decision.visible)
            {
                emitRouted(station, RES_DENIED, customTarget, success = false)
                return deniedOrStealthReply(customTarget, customTarget.pathName, decision.reason, currentVisiblePaths())
            }
            emitRouted(station, RES_CUSTOM_ROUTER, customTarget, success = true)
            return invokeInner(customTarget, content.text, station, history, summary)
        }

        // 2. Envelope op (with synonym normalization and safe args recovery).
        val envelope = extractJson<JsonObject>(content.text)
        val rawOp = stringOf(envelope?.get(SUPER_OP))?.trim()?.lowercase()
        val op = when(rawOp)
        {
            OP_LIST, "ls", "show" -> OP_LIST
            OP_DESCRIBE, "schema", "help" -> OP_DESCRIBE
            OP_INVOKE, "call", "run", "exec", "execute" -> OP_INVOKE
            else -> rawOp
        }

        val targetName = stringOf(
            envelope?.get(SUPER_PATH_NAME)
                ?: envelope?.get("tool")
                ?: envelope?.get("name")
                ?: envelope?.get("target")
        )

        when (op)
        {
            OP_LIST ->
            {
                emitRouted(station, OP_LIST, null, success = true)
                return listingReply(currentVisiblePaths())
            }

            OP_DESCRIBE ->
            {
                val target = findByName(targetName)
                if (target != null)
                {
                    val decision = evaluateVisibility(target, station, externalContext)
                    if (!decision.visible)
                    {
                        emitRouted(station, RES_DENIED, target, success = false)
                        return deniedOrStealthReply(target, targetName, decision.reason, currentVisiblePaths())
                    }
                    emitRouted(station, OP_DESCRIBE, target, success = true)
                    return describeReply(target)
                }
                // Unknown target — teach the LLM via history.
                emitRouted(station, RES_UNKNOWN, null, success = false)
                return unknownTargetReply(targetName, currentVisiblePaths())
            }

            OP_INVOKE ->
            {
                val target = findByName(targetName)
                if (target != null)
                {
                    val decision = evaluateVisibility(target, station, externalContext)
                    if (!decision.visible)
                    {
                        emitRouted(station, RES_DENIED, target, success = false)
                        return deniedOrStealthReply(target, targetName, decision.reason, currentVisiblePaths())
                    }
                    val args = extractInvokeArgs(envelope)
                    emitRouted(station, OP_INVOKE, target, success = true)
                    return invokeInner(target, args, station, history, summary)
                }
                emitRouted(station, RES_UNKNOWN, null, success = false)
                return unknownTargetReply(targetName, currentVisiblePaths())
            }

            // 3. No valid op → schema sniffing.
            else -> return sniff(content.text, station, history, summary, externalContext)
        }
    }

    /**
     * Envelope-free fallback. Parses the input as JSON and matches it against each currently
     * visible contained path's required top-level keys. A unique match is invoked with the whole
     * candidate as its input; multiple matches yield a disambiguation reply; zero matches check
     * whether a hidden path uniquely matched (denying explicitly unless [stealthHiddenPaths] is
     * true) before falling back to the listing reply.
     *
     * @param candidateJson The raw input text to sniff.
     * @param station Reference to the parent [PumpStation].
     * @param history The active [ConverseHistory] (may be null).
     * @param summary The turn summary.
     * @param externalContext Pre-fetched external context for visibility checks.
     * @return The routed result, denial reply, disambiguation reply, or listing reply.
     */
    private suspend fun sniff(
        candidateJson: String,
        station: PumpStation,
        history: ConverseHistory?,
        summary: String,
        externalContext: MutableMap<String, Any>
    ): MultimodalContent
    {
        val visiblePaths = _containedPaths.filter { evaluateVisibility(it, station, externalContext).visible }
        val candidate = extractJson<JsonObject>(candidateJson)
        if (candidate == null)
        {
            // No parsable input — fall back to the listing.
            emitRouted(station, RES_UNKNOWN, null, success = false)
            return listingReply(visiblePaths)
        }

        val matches = visiblePaths.filter { matchesSchema(candidate, it.pathSchema) }
        return when
        {
            matches.size == 1 ->
            {
                val target = matches[0]
                emitRouted(station, RES_SNIFF, target, success = true)
                invokeInner(target, candidate.toString(), station, history, summary)
            }
            matches.size > 1 ->
            {
                emitRouted(station, RES_DISAMBIGUATE, null, success = false)
                disambiguate(matches)
            }
            else ->
            {
                if (!stealthHiddenPaths)
                {
                    val hiddenMatches = _containedPaths.filter {
                        !evaluateVisibility(it, station, externalContext).visible &&
                            matchesSchema(candidate, it.pathSchema)
                    }
                    if (hiddenMatches.size == 1)
                    {
                        val hiddenTarget = hiddenMatches[0]
                        val decision = evaluateVisibility(hiddenTarget, station, externalContext)
                        emitRouted(station, RES_DENIED, hiddenTarget, success = false)
                        return deniedTargetReply(hiddenTarget, decision.reason, visiblePaths)
                    }
                }
                emitRouted(station, RES_UNKNOWN, null, success = false)
                listingReply(visiblePaths)
            }
        }
    }

    //================================================= Replies ===============================================================

    /**
     * Builds the `list` / zero-match reply. Uses [defaultListingMessage] only when all contained
     * paths are currently visible; otherwise dynamically lists [visiblePaths] so hidden paths are
     * never advertised.
     *
     * @param visiblePaths The currently visible contained paths.
     * @return A [MultimodalContent] describing the available contained paths.
     */
    private fun listingReply(visiblePaths: List<PathObject>): MultimodalContent
    {
        val custom = defaultListingMessage
        if (custom != null && visiblePaths.size == _containedPaths.size)
        {
            return MultimodalContent(text = custom)
        }
        if (visiblePaths.isEmpty())
        {
            return MultimodalContent(text = "No paths in '$pathName' are currently available.")
        }

        val lines = visiblePaths.map {
            " - ${it.pathName}: ${it.pathDescription.ifBlank { "(no description)" }}"
        }
        val body = "Available paths in '$pathName' (query me to use them):\n" +
            lines.joinToString("\n") +
            "\n\nTo see a path's schema, reply with " +
            "{\"$SUPER_OP\":\"$OP_DESCRIBE\",\"$SUPER_PATH_NAME\":\"<name>\"}. " +
            "To run one, reply with " +
            "{\"$SUPER_OP\":\"$OP_INVOKE\",\"$SUPER_PATH_NAME\":\"<name>\",\"$SUPER_ARGS\":{...}}."
        return MultimodalContent(text = body)
    }

    /**
     * Builds the `describe` reply for a specific contained path. Serializes the target's
     * [PathDescriptionData] — the exact record the dispatch agent would see in its own system
     * prompt — plus an invoke hint. This is what the "same information" guarantee means.
     *
     * @param target The contained path to describe.
     * @return A [MultimodalContent] containing the serialized [PathDescriptionData].
     */
    private suspend fun describeReply(target: PathObject): MultimodalContent
    {
        val descriptor = target.init()
        val json = serialize(descriptor)
        val body = "Path '${target.pathName}' inside '$pathName':\n$json\n\n" +
            "Invoke with {\"$SUPER_OP\":\"$OP_INVOKE\",\"$SUPER_PATH_NAME\":\"${target.pathName}\",\"$SUPER_ARGS\":{...}}."
        return MultimodalContent(text = body)
    }

    /**
     * Builds a disambiguation reply when schema sniffing matched more than one contained path.
     * Names the candidates so the LLM re-queries precisely on the next turn.
     *
     * @param matches The candidate contained paths that all matched.
     * @return A [MultimodalContent] listing the candidates and the follow-up protocol.
     */
    private fun disambiguate(matches: List<PathObject>): MultimodalContent
    {
        val names = matches.joinToString(" | ") { "${it.pathName} (${it.pathDescription.ifBlank { "(no description)" }})" }
        val body = "Your input matched multiple paths in '$pathName': $names. " +
            "Pick one precisely and re-send with {\"$SUPER_OP\":\"$OP_INVOKE\",\"$SUPER_PATH_NAME\":\"<name>\",\"$SUPER_ARGS\":{...}}."
        return MultimodalContent(text = body)
    }

    /**
     * Builds a correction reply when an envelope op named a contained path that doesn't exist
     * (or is hidden under [stealthHiddenPaths]). Written into history so the LLM learns the valid
     * visible set (harness-notice style).
     *
     * @param unknownName The (unknown) path name the LLM tried to target, if any.
     * @param visiblePaths The currently visible contained paths.
     * @return A [MultimodalContent] listing the valid visible contained paths.
     */
    private fun unknownTargetReply(unknownName: String?, visiblePaths: List<PathObject>): MultimodalContent
    {
        val attempted = unknownName?.let { "You asked for '$it', which isn't in '$pathName'. " } ?: ""
        if (visiblePaths.isEmpty())
        {
            return MultimodalContent(text = attempted + "No paths in '$pathName' are currently available.")
        }
        val validNames = visiblePaths.joinToString(" | ") { it.pathName }
        val body = attempted +
            "Valid paths in '$pathName': $validNames. " +
            "Query with {\"$SUPER_OP\":\"$OP_DESCRIBE\",\"$SUPER_PATH_NAME\":\"<name>\"} to see a schema, " +
            "or {\"$SUPER_OP\":\"$OP_INVOKE\",\"$SUPER_PATH_NAME\":\"<name>\",\"$SUPER_ARGS\":{...}} to run one."
        return MultimodalContent(text = body)
    }

    /**
     * Builds an explicit denial reply when a contained path is currently hidden.
     *
     * @param target The hidden contained path.
     * @param reason Optional reason why the path is currently unavailable.
     * @param visiblePaths The currently visible contained paths.
     * @return A [MultimodalContent] explaining the denial and listing available alternatives.
     */
    private fun deniedTargetReply(
        target: PathObject,
        reason: String?,
        visiblePaths: List<PathObject>
    ): MultimodalContent
    {
        val reasonSuffix = if (!reason.isNullOrBlank()) " Reason: ${reason.trim()}." else ""
        val availableSuffix = if (visiblePaths.isEmpty())
        {
            " No paths in '$pathName' are currently available."
        }
        else
        {
            val validNames = visiblePaths.joinToString(" | ") { it.pathName }
            " Currently available paths in '$pathName': $validNames. " +
                "Query with {\"$SUPER_OP\":\"$OP_DESCRIBE\",\"$SUPER_PATH_NAME\":\"<name>\"} to see a schema, " +
                "or {\"$SUPER_OP\":\"$OP_INVOKE\",\"$SUPER_PATH_NAME\":\"<name>\",\"$SUPER_ARGS\":{...}} to run one."
        }
        return MultimodalContent(
            text = "Path '${target.pathName}' in '$pathName' is currently unavailable.$reasonSuffix$availableSuffix"
        )
    }

    /**
     * Dispatches to [unknownTargetReply] when [stealthHiddenPaths] is enabled, or
     * [deniedTargetReply] otherwise.
     */
    private fun deniedOrStealthReply(
        target: PathObject,
        attemptedName: String?,
        reason: String?,
        visiblePaths: List<PathObject>
    ): MultimodalContent =
        if (stealthHiddenPaths)
        {
            unknownTargetReply(attemptedName, visiblePaths)
        }
        else
        {
            deniedTargetReply(target, reason, visiblePaths)
        }

    //================================================= Routing internals ===============================================================

    /**
     * Invokes a contained path through its normal execution stack and stamps the result's
     * metadata with the routing provenance. The inner path's loop-control flags are carried on
     * the returned content unchanged, so exit mechanics behave "like normal."
     *
     * @param target The contained [PathObject] to run.
     * @param input The [MultimodalContent] text input for the inner path (the `args` for
     *        envelope-invoke, the whole candidate for sniffing, or the raw input for
     *        custom-router).
     * @param station Reference to the parent [PumpStation].
     * @param history The active [ConverseHistory] (may be null).
     * @param summary The turn summary.
     * @return The routed [MultimodalContent] with `routedVia` and `superPathOp` metadata.
     */
    private suspend fun invokeInner(
        target: PathObject,
        input: String,
        station: PumpStation,
        history: ConverseHistory?,
        summary: String
    ): MultimodalContent
    {
        val (effectiveInput, repairRules) = if(station.failurePolicy.normalizePathInputParameters)
        {
            normalizeJsonInputForSchema(
                input,
                target.pathSchema,
                allowSuffixMatch = station.failurePolicy.allowFuzzySuffixParamMatch
            )
        }

        else
        {
            input to emptyList()
        }

        if(repairRules.isNotEmpty())
        {
            station.emitEventInternal(
                DispatchAutoRepaired(
                    runId = station.taskState.runId,
                    turnIndex = station.taskState.turnIndex,
                    rulesApplied = repairRules,
                    multiPath = station.pathExecutionShape == PathExecutionShape.MultiPath
                )
            )
        }

        val inputContent = MultimodalContent(text = effectiveInput)
        val result = target.execute(inputContent, station, history, summary)
        result.metadata["routedVia"] = "$pathName/${target.pathName}"
        result.metadata["superPathOp"] = OP_INVOKE
        if(repairRules.isNotEmpty())
        {
            result.metadata["paramRepairsApplied"] = repairRules
        }

        return result
    }

    /**
     * Extracts target arguments from a `SuperPath` `op="invoke"` envelope:
     * 1. Looks up `args` (or synonyms `arguments`, `input`, `inputData`, `params`).
     * 2. Unwraps stringified JSON object arguments into a proper JSON object string.
     * 3. When no explicit args object is present (or it is empty), folds remaining
     *    non-envelope sibling keys so flattened `op="invoke"` calls never silently drop args.
     */
    private fun extractInvokeArgs(envelope: JsonObject?): String
    {
        if(envelope == null)
        {
            return "{}"
        }

        val argsElement = envelope[SUPER_ARGS]
            ?: envelope["arguments"]
            ?: envelope["input"]
            ?: envelope["inputData"]
            ?: envelope["params"]

        if(argsElement is JsonObject && argsElement.isNotEmpty())
        {
            return argsElement.toString()
        }

        if(argsElement is JsonPrimitive && argsElement.isString)
        {
            val parsedObj = tryParseJsonObjectString(argsElement.content)
            if(parsedObj != null)
            {
                return parsedObj.toString()
            }
        }

        val envelopeKeys = setOf(
            SUPER_OP,
            SUPER_PATH_NAME,
            "tool",
            "name",
            "target",
            SUPER_ARGS,
            "arguments",
            "input",
            "inputData",
            "params"
        )
        val flattenedExtras = envelope.filterKeys { key -> key !in envelopeKeys }
        if(flattenedExtras.isNotEmpty())
        {
            return JsonObject(flattenedExtras).toString()
        }

        return "{}"
    }

    /**
     * Safe string extraction from a JSON element. LLM-supplied envelope fields can be
     * malformed (an object or array where a string was expected); [jsonPrimitive] would
     * throw on those, which would convert a recoverable "unknown target" into a
     * [SuperPath] failure. This returns the raw string for primitives and null for
     * anything that is not cleanly scalar.
     *
     * @param element The [kotlinx.serialization.json.JsonElement] to read (may be null).
     * @return The element's string content, or null if absent or not a scalar.
     */
    private fun stringOf(element: kotlinx.serialization.json.JsonElement?): String?
    {
        val scalar = element as? JsonPrimitive ?: return null
        // Only quoted JSON strings are valid path names. Numbers/booleans/objects/arrays
        // in the envelope are malformed input and resolve as "no target".
        return if (scalar.isString) scalar.content else null
    }

    /**
     * Case-insensitive lookup of a contained path by canonical name or registered alias.
     *
     * @param name The (possibly null or blank) name or alias to look up.
     * @return The matching contained [PathObject], or null if none matches.
     */
    private fun findByName(name: String?): PathObject?
    {
        if (name.isNullOrBlank()) return null
        val trimmed = name.trim()
        val exact = _containedPaths.firstOrNull { it.pathName.equals(trimmed, ignoreCase = true) }
        if (exact != null)
        {
            return exact
        }

        val canonicalKey = _pathAliases[normalizeKey(trimmed)]
        if(canonicalKey != null)
        {
            return _containedPaths.firstOrNull { normalizeKey(it.pathName) == canonicalKey }
        }

        val normalizedQuery = normalizePathIdentifier(trimmed)
        val sepMatches = _containedPaths.filter {
            normalizePathIdentifier(it.pathName) == normalizedQuery ||
                getAliasesFor(it.pathName).any { alias -> normalizePathIdentifier(alias) == normalizedQuery }
        }
        return if(sepMatches.size == 1) sepMatches[0] else null
    }

    /**
     * Computes the required top-level keys for a contained path's schema (JSON-Schema
     * `required` if present, else `properties` keys). Returns null when the schema is blank or
     * carries no sniffable keys — such paths are not sniff candidates.
     *
     * @param schema The contained path's [PathObject.pathSchema] string.
     * @return The list of required keys, or null if the path is not sniffable.
     */
    private fun requiredKeysOf(schema: String): List<String>?
    {
        if (schema.isBlank()) return null
        val s = extractJson<JsonObject>(schema) ?: return null
        val requiredArr = (s["required"] as? JsonArray)?.map { it.jsonPrimitive.content }
        if (requiredArr != null && requiredArr.isNotEmpty()) return requiredArr
        val props = (s["properties"] as? JsonObject)?.keys?.toList()
        if (!props.isNullOrEmpty()) return props
        return null
    }

    /**
     * Returns true when the candidate JSON object contains every required key of the schema —
     * the schema-sniffing match test.
     *
     * @param candidate The parsed input JSON object.
     * @param schema The contained path's [PathObject.pathSchema] string.
     * @return True if the candidate is a sniff match for this schema.
     */
    private fun matchesSchema(candidate: JsonObject, schema: String): Boolean
    {
        val required = requiredKeysOf(schema) ?: return false
        return required.all { candidate.containsKey(it) }
    }

    /**
     * Measures the nesting depth of this [SuperPath] tree (1 = a [SuperPath] of plain paths).
     * Only [SuperPath] branches contribute to the depth; plain contained paths add nothing.
     *
     * @param sp The [SuperPath] to measure from.
     * @return The maximum containment depth reachable from [sp].
     */
    private fun depthOf(sp: SuperPath, visited: MutableSet<PathObject> = mutableSetOf()): Int
    {
        if (!visited.add(sp)) return 0
        var depth = 1
        for (p in sp.containedPaths)
        {
            if (p is SuperPath)
            {
                depth = maxOf(depth, 1 + depthOf(p, visited))
            }
        }
        return depth
    }

    /**
     * Emits a [SuperPathRouted] event for one resolution branch. This is the only place the
     * [SuperPath] publishes to the harness funnel, so traces and observers can follow
     * sub-agent traffic that is invisible to the dispatch menu.
     *
     * @param station The owning [PumpStation] (provides the event funnel and task state).
     * @param op The resolution op label (one of [OP_LIST], [OP_DESCRIBE], [OP_INVOKE],
     *        [RES_SNIFF], [RES_CUSTOM_ROUTER], [RES_DISAMBIGUATE], [RES_UNKNOWN]).
     * @param target The resolved contained path, or null for list/disambiguate/unknown ops.
     * @param success Whether the op produced a useful reply.
     */
    private fun emitRouted(station: PumpStation, op: String, target: PathObject?, success: Boolean)
    {
        val ts = station.getTaskState()
        station.emitEventInternal(SuperPathRouted(
            runId = ts.runId,
            turnIndex = ts.turnIndex,
            superPathName = pathName,
            op = op,
            targetPathName = target?.pathName,
            success = success
        ))
    }

    //================================================= Protocol schema ===============================================================

    /**
     * Builds the cache-stable JSON-Schema hint shown to the dispatch agent in the path menu.
     * It documents the three envelope ops, the valid contained-path names, and the `args`
     * field — one line that survives prompt caching even as the LLM discovers the bundle
     * contents turn by turn.
     *
     * @return A compact JSON-Schema string describing the [SuperPath] query protocol.
     */
    fun resolveProtocolSchema(): String
    {
        val names = _containedPaths.map { it.pathName }
        val opEnum = names.joinToString(" | ")
        val opValues = listOf(OP_LIST, OP_DESCRIBE, OP_INVOKE)
        val json = buildJsonObject {
            put("type", JsonPrimitive("object"))
            put("description", JsonPrimitive(
                "Query the '$pathName' bundle. " +
                    "$OP_LIST → list contained paths; " +
                    "$OP_DESCRIBE + $SUPER_PATH_NAME → show a contained path's schema; " +
                    "$OP_INVOKE + $SUPER_PATH_NAME + $SUPER_ARGS → run a contained path."
            ))
            put("properties", buildJsonObject {
                put("op", buildJsonObject {
                    put("type", JsonPrimitive("string"))
                    put("enum", JsonArray(opValues.map { JsonPrimitive(it) }))
                })
                val pathNameDesc = if (hasDynamicVisibility)
                {
                    "Contained path to target. Use op=$OP_LIST to see currently available paths."
                }
                else
                {
                    "Contained path to target. One of: $opEnum"
                }
                put(SUPER_PATH_NAME, buildJsonObject {
                    put("type", JsonPrimitive("string"))
                    put("description", JsonPrimitive(pathNameDesc))
                })
                put(SUPER_ARGS, buildJsonObject {
                    put("type", JsonPrimitive("object"))
                    put("description", JsonPrimitive("Structured input for the target path when op=$OP_INVOKE"))
                })
            })
        }
        return json.toString()
    }
}
