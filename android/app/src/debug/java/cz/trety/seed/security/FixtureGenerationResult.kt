package cz.trety.seed.security

/** Debug fixture completion state; a new transfer supersedes the previous result. */
internal class FixtureGenerationResult {
    private var result = -1
    private var generation = Any()
    @Synchronized fun begin(): (Int) -> Unit {
        val current = Any()
        generation = current
        result = -1
        return { value -> synchronized(this) { if (generation === current) result = value } }
    }
    @Synchronized fun read(): Int = result
}
