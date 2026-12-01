package com.TTT.Pipeline

/** Tracks active container runs and rejects implementation-plan changes until they finish. */
internal class ImplementationPlanLifecycleGuard
{
    private val monitor = Any()
    private var activeExecutions = 0

    /** Record that one container execution has entered its guarded region. */
    fun beginExecution()
    {
        synchronized(monitor) { activeExecutions++ }
    }

    /** Record completion of one guarded execution. */
    fun endExecution()
    {
        synchronized(monitor)
        {
            check(activeExecutions > 0) {
                "Implementation-plan execution lifecycle ended without a matching begin."
            }
            activeExecutions--
        }
    }

    /**
     * Run a mutation atomically when no execution is active.
     *
     * @param block Configuration mutation to perform.
     * @return The block result.
     * @throws IllegalStateException if any execution is active.
     */
    fun <T> mutateBetweenExecutions(block: () -> T): T
    {
        synchronized(monitor)
        {
            check(activeExecutions == 0) {
                "Implementation plan cannot be changed while the container is executing."
            }
            return block()
        }
    }

    /** Return whether at least one guarded execution is active. */
    fun isExecutionActive(): Boolean = synchronized(monitor) { activeExecutions > 0 }
}
