# Cycle 268: Pipeline data class factories + per-field accessors

## Goal
Bridge the 4 most-impactful Pipeline data classes (ParticipantOpinion,
VotingResult, ModeratorDirective, DiscussionDecision) as standalone
HandleKinds. Previously these were only accessible as JSON lists/maps
on the parent Junction/DiscussionState/JunctionWorkflowState.

## Exports added
- **PARTICIPANT_OPINION** (16 exports): factory + release + 5 string
  get/set pairs (participantName, opinion, vote, reasoning, rawOutput)
  + 1 int get/set pair (roundNumber) + 1 double get/set pair
  (confidence)
- **VOTING_RESULT** (12 exports): factory + release + 1 string get/set
  pair (option) + 2 double get/set pairs (weight, percentage) + 1
  boolean get/set pair (thresholdMet) + 1 JSON list get/set pair
  (supporters)
- **MODERATOR_DIRECTIVE** (12 exports): factory + release + 3 string
  get/set pairs (finalDecision, nextRoundPrompt, notes) + 1 boolean
  get/set pair (continueDiscussion) + 1 JSON list get/set pair
  (selectedParticipants)
- **DISCUSSION_DECISION** (18 exports): factory + release + 3 string
  get/set pairs (topic, decision, moderatorNotes) + 1 boolean
  get/set pair (consensusReached) + 1 int get/set pair
  (roundsExecuted) + 1 ordinal get/set pair (strategy, enum
  DiscussionStrategy) + 2 JSON list/map get/set pairs
  (participantOpinions, voteResults)

Total: 4 new HandleKinds, 58 new C ABI exports.

## Pattern used
- Factory: `Class.forName("com.TTT.Pipeline.X").getDeclaredConstructor().apply { isAccessible = true }.newInstance()`
  then `HandleRegistry.allocate(HandleKind.X, obj)`.
- Per-field: `entry.target.javaClass.getDeclaredField(name).apply { isAccessible = true }` then read/write.
- Enum ordinal: compare raw value against `entries` to find ordinal.
- Boolean: `if (f.getBoolean(target)) 1 else 0`.
- String: `copyStringOut((f.get(target) as? String) ?: "", buffer, bufferSize)`.
- JSON list/map: `com.TTT.Util.serialize(f.get(target) as? List<*>)` for getter; `com.TTT.Util.deserialize<MutableList<X>>(jsonStr)` for setter.

## Test
`test_pipeline_data_classes_cycle268_lifecycle` exercises factory +
per-field setters + getters + release + invalid-handle rejection for
all 4 data classes.

## Verification
- C source compiles cleanly (no new warnings, no new errors).
- Pre-existing warnings (volatile qualifier in `on_transformation` /
  `on_p2p_request`, unused `test_context_lock_lifecycle`) unchanged.
- Pre-existing linker error (`cannot find -ltpipe-abi`) unchanged —
  OOM build situation.
