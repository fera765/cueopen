package dev.fluwy.app.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyRulesTest {
    @Test fun disabledKindIsHidden() {
        val p = NotifyRules.Prefs(disabled = setOf("DONE"))
        assertFalse(NotifyRules.allowSystem(p, "DONE", false, 12))
        assertTrue(NotifyRules.allowSystem(p, "FAILURE", false, 12))
    }

    @Test fun quietHoursCrossMidnight() {
        val p = NotifyRules.Prefs(quietEnabled = true, quietFrom = 22, quietTo = 7)
        assertTrue(NotifyRules.inQuiet(p, 23)); assertTrue(NotifyRules.inQuiet(p, 3)); assertFalse(NotifyRules.inQuiet(p, 7)); assertFalse(NotifyRules.inQuiet(p, 15))
        assertFalse(NotifyRules.allowSystem(p, "DONE", false, 23))
        assertTrue(NotifyRules.allowSystem(p, "APPROVAL", true, 23))
    }

    @Test fun criticalApprovalAlwaysShows() {
        val p = NotifyRules.Prefs(disabled = setOf("APPROVAL"))
        assertFalse(NotifyRules.allowSystem(p, "APPROVAL", false, 12))
        assertTrue(NotifyRules.allowSystem(p, "APPROVAL", true, 12))
    }
}
