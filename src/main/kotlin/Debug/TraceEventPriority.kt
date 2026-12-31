package com.TTT.Debug

/**
 * Coarse trace visibility buckets used by the event filter.
 */
enum class TraceEventPriority {
    CRITICAL,    // MINIMAL level events
    STANDARD,    // NORMAL level events  
    DETAILED,    // VERBOSE level events
    INTERNAL     // DEBUG level events
}

/**
 * Maps trace event types to the visibility level expected by the trace viewer.
 */
object EventPriorityMapper
{
    /**
     * Map a trace event to the display priority used by the trace filters.
     *
     * Harness lifecycle markers stay visible at normal trace detail levels, while phase plumbing and internal
     * bookkeeping are progressively gated behind more verbose views.
     *
     * @param eventType The event to classify.
     * @return The priority bucket that controls trace visibility.
     */
    fun getPriority(eventType: TraceEventType): TraceEventPriority {
        return when(eventType) {
            // Existing CRITICAL events
            TraceEventType.PIPE_FAILURE,
            // A retry is a failing pipe's first symptom: a pipe that retries is a pipe that
            // has failed at least once, and a run that exhausts its budget ends the turn.
            // Keeping it below CRITICAL silently drops the retry steps from a MINIMAL capture.
            TraceEventType.PIPE_RETRY,
            TraceEventType.API_CALL_FAILURE,
            TraceEventType.PIPELINE_TERMINATION,
            // New Manifold / Junction CRITICAL events
            TraceEventType.MANIFOLD_FAILURE,
            TraceEventType.P2P_COMMUNICATION_FAILURE,
            TraceEventType.AGENT_REQUEST_INVALID,
            TraceEventType.JUNCTION_FAILURE,
            TraceEventType.JUNCTION_WORKFLOW_FAILURE,
            TraceEventType.DISTRIBUTION_GRID_FAILURE,
            // New Splitter CRITICAL events
            TraceEventType.SPLITTER_FAILURE,
            // PumpStation CRITICAL events
            //
            // Failure, anomaly, and trip signals are the events a developer needs to see at MINIMAL detail level.
            TraceEventType.PUMP_STATION_FAILED,
            TraceEventType.PUMP_STATION_PATH_FAILED,
            TraceEventType.PUMP_STATION_PATH_BATCH_FAILED,
            TraceEventType.PUMP_STATION_LOOP_GUARD_TRIPPED,
            TraceEventType.PUMP_STATION_CONTEXT_BLOWOUT_DETECTED,
            TraceEventType.PUMP_STATION_COMPACTION_INFLATED,
            TraceEventType.PUMP_STATION_COMPACTION_ROLLED_BACK,
            TraceEventType.PUMP_STATION_COMPACTION_HANDED_OFF,
            TraceEventType.PUMP_STATION_INTERRUPT_OVERFLOW_DROPPED,
            TraceEventType.PUMP_STATION_HARNESS_WARNING -> TraceEventPriority.CRITICAL
            
            // Existing STANDARD events
            TraceEventType.PIPE_START,
            TraceEventType.PIPE_SUCCESS,
            TraceEventType.API_CALL_START,
            TraceEventType.API_CALL_SUCCESS,
            // New Manifold / Junction STANDARD events
            //
            // Harness-level lifecycle markers stay at STANDARD priority so they appear in normal trace output
            // without drowning out detailed phase-by-phase events.
            TraceEventType.MANIFOLD_START,
            TraceEventType.MANIFOLD_END,
            TraceEventType.MANIFOLD_SUCCESS,
            TraceEventType.MANIFOLD_INIT_CHECK,
            TraceEventType.JUNCTION_START,
            TraceEventType.JUNCTION_END,
            TraceEventType.JUNCTION_SUCCESS,
            TraceEventType.JUNCTION_PAUSE,
            TraceEventType.JUNCTION_RESUME,
            TraceEventType.JUNCTION_WORKFLOW_START,
            TraceEventType.JUNCTION_WORKFLOW_END,
            TraceEventType.JUNCTION_WORKFLOW_SUCCESS,
            TraceEventType.JUNCTION_HANDOFF,
            TraceEventType.DISTRIBUTION_GRID_INIT,
            TraceEventType.DISTRIBUTION_GRID_PAUSE,
            TraceEventType.DISTRIBUTION_GRID_RESUME,
            TraceEventType.DISTRIBUTION_GRID_RUNTIME_RESET,
            TraceEventType.DISTRIBUTION_GRID_START,
            TraceEventType.DISTRIBUTION_GRID_END,
            TraceEventType.DISTRIBUTION_GRID_SUCCESS,
            TraceEventType.DISTRIBUTION_GRID_PEER_HANDOFF,
            TraceEventType.DISTRIBUTION_GRID_PEER_RESPONSE,
            TraceEventType.DISTRIBUTION_GRID_REGISTRY_PROBE,
            TraceEventType.DISTRIBUTION_GRID_REGISTRY_REGISTRATION,
            TraceEventType.DISTRIBUTION_GRID_REGISTRY_LEASE_RENEWAL,
            TraceEventType.DISTRIBUTION_GRID_REGISTRY_QUERY,
            TraceEventType.DISTRIBUTION_GRID_PUBLIC_LISTING,
            TraceEventType.DISTRIBUTION_GRID_PUBLIC_LISTING_AUTO_RENEW,
            TraceEventType.DISTRIBUTION_GRID_ROUTER_DECISION,
            TraceEventType.DISTRIBUTION_GRID_LOCAL_WORKER_DISPATCH,
            TraceEventType.DISTRIBUTION_GRID_LOCAL_WORKER_RESPONSE,
            TraceEventType.DISTRIBUTION_GRID_RETURN_ROUTING,
            TraceEventType.DISTRIBUTION_GRID_SESSION_HANDSHAKE,
            TraceEventType.MANAGER_DECISION,
            TraceEventType.AGENT_DISPATCH,
            TraceEventType.AGENT_RESPONSE,
            TraceEventType.P2P_REQUEST_START,
            TraceEventType.P2P_REQUEST_SUCCESS,
            TraceEventType.P2P_REQUEST_FAILURE,
            // New Splitter STANDARD events
            TraceEventType.SPLITTER_START,
            TraceEventType.SPLITTER_END,
            TraceEventType.SPLITTER_SUCCESS,
            TraceEventType.SPLITTER_PIPELINE_COMPLETION,
            // PumpStation STANDARD events
            //
            // Lifecycle markers, state transitions, and per-turn completion events are visible at NORMAL so the
            // state ribbon and turn cards always render even with concise logging.
            TraceEventType.PUMP_STATION_STARTED,
            TraceEventType.PUMP_STATION_COMPLETED,
            TraceEventType.PUMP_STATION_SUSPENDED,
            TraceEventType.PUMP_STATION_RESUMED,
            TraceEventType.PUMP_STATION_HEALTH_CHECK_COMPLETED,
            TraceEventType.PUMP_STATION_JUDGE_COMPLETED,
            TraceEventType.PUMP_STATION_DISPATCH_COMPLETED,
            TraceEventType.PUMP_STATION_MEMORY_UPDATE_COMPLETED,
            TraceEventType.PUMP_STATION_GOAL_VALIDATION_COMPLETED,
            TraceEventType.PUMP_STATION_POST_GOAL_COMPLETED,
            TraceEventType.PUMP_STATION_PATH_SELECTED,
            TraceEventType.PUMP_STATION_PATH_STARTED,
            TraceEventType.PUMP_STATION_PATH_COMPLETED,
            TraceEventType.PUMP_STATION_PATH_HIDDEN,
            TraceEventType.PUMP_STATION_PATH_BATCH_COMPLETED,
            TraceEventType.PUMP_STATION_RESERVE_PATH_REVEALED,
            TraceEventType.PUMP_STATION_SUPERPATH_VISIBILITY_CHANGED,
            TraceEventType.PUMP_STATION_SAFE_PRUNE_APPLIED,
            TraceEventType.PUMP_STATION_STEERING_INJECTED,
            TraceEventType.PUMP_STATION_INTERRUPT_FIRED,
            TraceEventType.PUMP_STATION_WAIT_COMPLETED,
            TraceEventType.PUMP_STATION_GATEWAY_STAGE_ADVANCED -> TraceEventPriority.STANDARD
            
            // Existing DETAILED events
            //
            // Phase transitions, vote tallies, and request plumbing are intentionally more verbose than the
            // top-level lifecycle markers because they are the events you need when diagnosing a broken harness.
            TraceEventType.POST_GENERATE,
            TraceEventType.VALIDATION_START,
            TraceEventType.VALIDATION_SUCCESS,
            TraceEventType.VALIDATION_FAILURE,
            TraceEventType.TRANSFORMATION_START,
            TraceEventType.TRANSFORMATION_SUCCESS,
            TraceEventType.TRANSFORMATION_FAILURE,
            TraceEventType.CONTEXT_PULL,
            TraceEventType.PRE_INVOKE,
            TraceEventType.CONTEXT_TRUNCATE,
            // New Manifold / Junction DETAILED events
            TraceEventType.MANAGER_TASK_ANALYSIS,
            TraceEventType.MANAGER_AGENT_SELECTION,
            TraceEventType.TASK_PROGRESS_UPDATE,
            TraceEventType.TASK_COMPLETION_CHECK,
            TraceEventType.TASK_NEXT_STEPS,
            TraceEventType.AGENT_REQUEST_VALIDATION,
            TraceEventType.AGENT_RESPONSE_PROCESSING,
            TraceEventType.P2P_TRANSPORT_SEND,
            TraceEventType.P2P_TRANSPORT_RECEIVE,
            TraceEventType.PCP_CONTEXT_TRANSFER,
            TraceEventType.JUNCTION_ROUND_START,
            TraceEventType.JUNCTION_ROUND_END,
            TraceEventType.JUNCTION_VOTE_TALLY,
            TraceEventType.JUNCTION_CONSENSUS_CHECK,
            TraceEventType.JUNCTION_PARTICIPANT_DISPATCH,
            TraceEventType.JUNCTION_PARTICIPANT_RESPONSE,
            TraceEventType.JUNCTION_PHASE_START,
            TraceEventType.JUNCTION_PHASE_END,
            TraceEventType.DISTRIBUTION_GRID_VALIDATION_START,
            TraceEventType.DISTRIBUTION_GRID_VALIDATION_SUCCESS,
            TraceEventType.DISTRIBUTION_GRID_VALIDATION_FAILURE,
            TraceEventType.DISTRIBUTION_GRID_MEMORY_ENVELOPE,
            TraceEventType.DISTRIBUTION_GRID_POLICY_EVALUATION,
            TraceEventType.DISTRIBUTION_GRID_BOOTSTRAP_CATALOG_PULL,
            TraceEventType.DISTRIBUTION_GRID_DISCOVERY_ADMISSION,
            TraceEventType.DISTRIBUTION_GRID_DURABILITY_CHECKPOINT,
            // New Splitter DETAILED events
            TraceEventType.SPLITTER_CONTENT_DISTRIBUTION,
            TraceEventType.SPLITTER_PIPELINE_DISPATCH,
            TraceEventType.SPLITTER_PIPELINE_CALLBACK,
            TraceEventType.SPLITTER_COMPLETION_CALLBACK,
            // PumpStation DETAILED events
            //
            // Phase-start markers, repair/safety/gateway evaluations, and async/background agent completions are
            // behind VERBOSE — they make the turn cards precise without flooding MINIMAL/NORMAL views.
            TraceEventType.PUMP_STATION_HEALTH_CHECK_STARTED,
            TraceEventType.PUMP_STATION_JUDGE_STARTED,
            TraceEventType.PUMP_STATION_DISPATCH_STARTED,
            TraceEventType.PUMP_STATION_DISPATCH_REPAIR_STARTED,
            TraceEventType.PUMP_STATION_DISPATCH_AUTO_REPAIRED,
            TraceEventType.PUMP_STATION_JUDGE_SKIPPED,
            TraceEventType.PUMP_STATION_PATH_SAFETY_STARTED,
            TraceEventType.PUMP_STATION_PATH_SAFETY_COMPLETED,
            TraceEventType.PUMP_STATION_PATH_VALIDATION_COMPLETED,
            TraceEventType.PUMP_STATION_PATH_BATCH_STARTED,
            TraceEventType.PUMP_STATION_INTERVENTION_STARTED,
            TraceEventType.PUMP_STATION_INTERVENTION_COMPLETED,
            TraceEventType.PUMP_STATION_FOREGROUND_AGENT_COMPLETED,
            TraceEventType.PUMP_STATION_BACKGROUND_AGENT_QUEUED,
            TraceEventType.PUMP_STATION_NESTED_P2P_COMPLETED,
            TraceEventType.PUMP_STATION_ASYNC_TURN_APPENDED,
            TraceEventType.PUMP_STATION_MEMORY_UPDATE_STARTED,
            TraceEventType.PUMP_STATION_MEMORY_WRITE_EVALUATED,
            TraceEventType.PUMP_STATION_COMPACTION_STARTED,
            TraceEventType.PUMP_STATION_COMPACTION_COMPLETED,
            TraceEventType.PUMP_STATION_GOAL_VALIDATION_STARTED,
            TraceEventType.PUMP_STATION_STASH_CREATED,
            TraceEventType.PUMP_STATION_WAIT_STARTED,
            TraceEventType.PUMP_STATION_SUPERPATH_ROUTED,
            TraceEventType.PUMP_STATION_FORCE_APPLIED,
            TraceEventType.PUMP_STATION_GATEWAY_EVALUATED -> TraceEventPriority.DETAILED
            
            // Existing INTERNAL events
            //
            // Internal events are noisy bookkeeping details and should only surface at DEBUG detail levels.
            TraceEventType.PIPE_END,
            TraceEventType.BRANCH_PIPE_TRIGGERED,
            // New Manifold INTERNAL events
            TraceEventType.MANIFOLD_LOOP_ITERATION,
            TraceEventType.MANIFOLD_TERMINATION_CHECK,
            TraceEventType.CONVERSE_HISTORY_UPDATE,
            TraceEventType.MANIFOLD_RECOVERY_ATTEMPT,
            TraceEventType.DISTRIBUTION_GRID_LOOP_GUARD,
            // New Splitter INTERNAL events
            TraceEventType.SPLITTER_PARALLEL_START,
            TraceEventType.SPLITTER_PARALLEL_AWAIT,
            TraceEventType.SPLITTER_RESULT_COLLECTION,
            // PumpStation INTERNAL events
            //
            // Dry-run and skipped-subsystem bookkeeping events surface only at DEBUG detail level.
            TraceEventType.PUMP_STATION_SAFE_PRUNE_DRY_RUN_COMPLETED,
            TraceEventType.PUMP_STATION_FORCE_SKIPPED,
            TraceEventType.PUMP_STATION_GATEWAY_SKIPPED -> TraceEventPriority.INTERNAL
            
            // Default case for any unmapped events
            else -> TraceEventPriority.STANDARD
        }
    }
    
    /**
     * Decide whether a trace event should be emitted for the requested detail level.
     *
     * @param eventType The event being evaluated.
     * @param detailLevel The requested trace verbosity.
     * @return True when the event belongs in the requested output stream.
     */
    fun shouldTrace(eventType: TraceEventType, detailLevel: TraceDetailLevel): Boolean {
        val priority = getPriority(eventType)
        return when(detailLevel) {
            TraceDetailLevel.MINIMAL -> priority == TraceEventPriority.CRITICAL
            TraceDetailLevel.NORMAL -> priority in listOf(TraceEventPriority.CRITICAL, TraceEventPriority.STANDARD)
            TraceDetailLevel.VERBOSE -> priority in listOf(TraceEventPriority.CRITICAL, TraceEventPriority.STANDARD, TraceEventPriority.DETAILED)
            TraceDetailLevel.DEBUG -> true // All events
        }
    }
}
