rootProject.name = "TPipe"

include("TPipe-Ollama")
include("TPipe-OpenRouter")
include("TPipe-Bedrock")
include("TPipe-MCP")
include("TPipe-AgentCore")
include("TPipe-Defaults")
include("TPipe-Tuner")
include("TPipe-TraceServer")
include("TPipe-GenericOpenAI")
include("TPipe-Codex")
if (providers.gradleProperty("tpipe.skipNative").orNull?.toBoolean() != true) {
    include("TPipe-Native")
}
include("agentcore-live-smoke")
