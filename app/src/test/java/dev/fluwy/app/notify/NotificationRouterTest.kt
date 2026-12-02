package dev.fluwy.app.notify

import dev.fluwy.app.notify.NotificationCenter.Category
import dev.fluwy.app.notify.NotificationRouter.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationRouterTest {
    @Test fun roundTripAllTargets() {
        listOf(Target.Chat("s 1/á", "item-9"), Target.Chat("abc"), Target.Flow("wf1", "run2"), Target.Flow("wf1"),
            Target.Task("t1"), Target.Screen("error_logs")).forEach { assertEquals(it, NotificationRouter.parse(NotificationRouter.uri(it))) }
    }

    @Test fun buildsExpectedUris() {
        assertEquals("fluwy://chat/abc?focus=x", NotificationRouter.uri(Target.Chat("abc", "x")))
        assertEquals("fluwy://flow/w/run/r", NotificationRouter.uri(Target.Flow("w", "r")))
        assertEquals("fluwy://task/t", NotificationRouter.uri(Target.Task("t")))
    }

    @Test fun rejectsInvalid() {
        assertNull(NotificationRouter.parse(null)); assertNull(NotificationRouter.parse("https://x/chat/1"))
        assertNull(NotificationRouter.parse("fluwy://chat/")); assertNull(NotificationRouter.parse("fluwy://nada/1"))
    }

    @Test fun mapsByType() {
        assertEquals(Target.Chat("s", "a"), NotificationRouter.forPost(Category.APPROVAL, "s", focus = "a"))
        assertEquals(Target.Chat("s"), NotificationRouter.forPost(Category.DONE, "s", focus = "a"))
        assertEquals(Target.Flow("w", "r"), NotificationRouter.forPost(Category.FAILURE, null, route = "workflow/w", flowId = "w", runId = "r"))
        assertEquals(Target.Task("t"), NotificationRouter.forPost(Category.DONE, null, taskId = "t"))
        assertEquals(Target.Chat("s"), NotificationRouter.forPost(Category.DONE, "s", taskId = "t"))
        assertEquals(Target.Flow("w", "r"), NotificationRouter.forPost(Category.DONE, null, route = "workflow/w?run=r"))
        assertEquals(Target.Screen("scheduled"), NotificationRouter.forPost(Category.TRIGGER, null))
        assertNull(NotificationRouter.forPost(Category.DONE, null))
    }

    @Test fun resolvesAndFallsBack() {
        assertEquals(NotificationRouter.Nav("chat/s", "a"), NotificationRouter.resolve(Target.Chat("s", "a")) { true })
        assertEquals("home", NotificationRouter.resolve(Target.Chat("s")) { false }.route)
        assertEquals("workflow/w?run=r", NotificationRouter.resolve(Target.Flow("w", "r")) { true }.route)
        val miss = NotificationRouter.resolve(Target.Task("t")) { false }
        assertEquals("scheduled", miss.route); assertNotEquals(null, miss.warning)
    }

    @Test fun stableRequestCodePerTarget() {
        assertEquals(NotificationRouter.requestCode(Target.Chat("a")), NotificationRouter.requestCode(Target.Chat("a")))
        assertNotEquals(NotificationRouter.requestCode(Target.Chat("a")), NotificationRouter.requestCode(Target.Chat("a", "x")))
    }
}
