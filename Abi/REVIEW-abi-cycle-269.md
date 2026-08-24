# Cycle 269: Pipeline workflow + path data class factories + per-field

## Goal
Bridge the remaining 7 public data classes from the Pipeline module
that did not have standalone HandleKinds in cycles 1-268. With this
cycle, every public data class reachable from Junction, Manifold,
PumpStation, and Connector/MultiConnector/Splitter/DistributionGrid
can be constructed, inspected, and modified entirely from the C ABI.

## Exports added
- **JUNCTION_WORKFLOW_PHASE_RESULT** (22 exports): factory + release
  + 4 string get/set pairs (participantName, text, instructions,
  notes) + 1 int get/set (cycleNumber) + 1 string get/set (rawOutput)
  + 3 bool get/set pairs (passed, repeatRequested, terminateRequested)
  + 1 ordinal get/set pair (phase: JunctionWorkflowPhase)
- **JUNCTION_WORKFLOW_OUTCOME** (14 exports): factory + release +
  3 string get/set pairs (topic, finalText, notes) + 1 int get/set
  (cyclesExecuted) + 2 bool get/set pairs (completed, handoffOnly) +
  1 ordinal get/set (recipe: JunctionWorkflowRecipe) + 1 JSON obj
  get/set (discussionDecision) + 1 JSON list get/set (phaseResults)
- **PATH_DESCRIPTION_DATA** (16 exports): factory + release + 3
  string get/set (name, description, inputSchema) + 1 nullable
  string get/set (agentTypeName) + 3 bool get/set pairs
  (hasInternalAgent, hasExecutionFunction, isRunsInBackground)
- **PATH_DESCRIPTION_LIST** (4 exports): factory + release + 1
  JSON list get/set pair (paths)
- **PATH_REQUEST** (8 exports): factory + release + 2 string
  get/set pairs (pathName, pathSchema) + 1 nullable string
  get/set pair (pathSelectionRationale)
- **MEMORY_ACTION_RESULT** (12 exports): factory + release + 2
  ordinal get/set pairs (memoryMode, memoryStrategy) + 2 bool
  get/set pairs (loreBookActive, summaryActive) + 1 double
  get/set (compactionPercent) + 1 JSON obj getter
  (budgetSettings)
- **FAILURE_ANALYSIS** (14 exports): factory + release + 1
  nullable string get/set (lastSuccessfulPipe) + 1 string
  get/set (failureReason) + 2 JSON list get/set pairs
  (suggestedFixes, executionPath) + 2 JSON obj getters
  (failurePoint, contextAtFailure)

Total: 7 new HandleKinds, 90 new C ABI exports.

## Pattern
- Same factory pattern as cycle 268: `Class.forName("...").getDeclaredConstructor().apply { isAccessible = true }.newInstance()`.
- PathDescriptionData's primary constructor has 7 required args,
  so the factory falls back to the no-arg secondary constructor
  if available, otherwise uses the max-arity constructor with null
  defaults.
- Nullable string fields: getter returns "null" sentinel when
  the value is null; setter interprets the string "null" as
  setting the field to Kotlin null.

## Test
`test_pipeline_workflow_path_classes_cycle269_lifecycle` exercises
all 7 data classes: factory + per-field setters + key getters +
release + invalid-handle rejection.

## Verification
- C source compiles cleanly.
- Pre-existing linker error unchanged.
- Pre-existing warnings unchanged.
