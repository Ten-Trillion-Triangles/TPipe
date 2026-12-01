package com.TTT.Pipe

/**
 * Normalize developer-supplied implementation guidance before attaching it to a pipe.
 * Blank values disable the overlay.
 *
 * @param plan Guidance text, or null to disable it.
 * @return The trimmed guidance, or null when disabled.
 */
internal fun normalizeImplementationPlan(plan: String?): String? =
    plan?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Compose an implementation-plan block with a raw system prompt without mutating that prompt.
 *
 * @param basePrompt The caller-owned system prompt.
 * @param implementationPlan Normalized or raw plan text; blank values are ignored.
 * @return The base prompt with one stable plan block appended when enabled.
 */
internal fun composeImplementationPlanPrompt(basePrompt: String, implementationPlan: String?): String
{
    val normalizedPlan = normalizeImplementationPlan(implementationPlan) ?: return basePrompt
    val planBlock = "Implementation plan:\n$normalizedPlan"
    if(basePrompt.isEmpty()) return planBlock

    val separator = when
    {
        basePrompt.endsWith("\n\n") -> ""
        basePrompt.endsWith("\n") -> "\n"
        else -> "\n\n"
    }
    return basePrompt + separator + planBlock
}
