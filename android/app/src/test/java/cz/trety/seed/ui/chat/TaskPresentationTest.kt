package cz.trety.seed.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskPresentationTest {
    private fun heading(task: ChatMessage.Task): String = task.heading

    @Test fun `worker task label never treats outcome source as an agent role`() {
        for (source in listOf(null, "backend", "middleman", "worker", "untrusted")) {
            val task = ChatMessage.Task("test", "failed", "The worker model request failed.", source)
            assertEquals("Worker task failed", heading(task))
            assertEquals("The worker model request failed.", task.summary)
        }
    }

    @Test fun `worker task labels are explicit for every lifecycle state`() {
        val labels = mapOf("pending" to "pending", "running" to "running", "completed" to "completed",
            "failed" to "failed", "cancel_pending" to "stopping", "cancelled" to "stopped", "interrupted" to "interrupted")
        for ((status, label) in labels) {
            assertEquals("Worker task $label", heading(ChatMessage.Task("test", status, null, null)))
        }
        assertEquals("Worker task", heading(ChatMessage.Task("test", "private-unknown", null, null)))
    }
}
