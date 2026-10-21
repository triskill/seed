package cz.trety.seed.security

import org.junit.Assert.assertEquals
import org.junit.Test

class FixtureGenerationResultTest {
    @Test fun cancelledOldCompletionCannotReplacePendingReusedRequest() {
        val results = FixtureGenerationResult()
        val old = results.begin()
        val current = results.begin()
        old(7)
        assertEquals(-1, results.read())
        current(0)
        assertEquals(0, results.read())
    }
    @Test fun cancelledOldCompletionCannotOverwriteCompletedReusedRequest() {
        val results = FixtureGenerationResult()
        val old = results.begin()
        val current = results.begin()
        current(0)
        old(7)
        assertEquals(0, results.read())
    }
    @Test fun completionBeforeReplacementIsResetAndCurrentCancellationIsPublished() {
        val results = FixtureGenerationResult()
        results.begin()(0)
        val current = results.begin()
        assertEquals(-1, results.read())
        current(7)
        assertEquals(7, results.read())
    }
}
