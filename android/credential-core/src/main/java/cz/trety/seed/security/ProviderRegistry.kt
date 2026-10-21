package cz.trety.seed.security

class ProtectedProvider internal constructor(
    val id: String,
    val chatUrl: String,
    val modelsUrl: String,
    internal val filename: String,
) {
    override fun toString() = "PROTECTED_PROVIDER"
}

/** Not the legacy provider catalog. No caller-selected URLs, headers, or paths. */
object ProviderRegistry {
    private val openrouter = ProtectedProvider("openrouter", "https://openrouter.ai/api/v1/chat/completions", "https://openrouter.ai/api/v1/models", "openrouter.record")
    internal val providers = listOf(openrouter)
    fun resolve(id: String): ProtectedProvider? = if (id == "openrouter") openrouter else null
}
