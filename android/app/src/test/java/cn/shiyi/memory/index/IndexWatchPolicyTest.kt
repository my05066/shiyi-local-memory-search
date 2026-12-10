package cn.shiyi.memory.index

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexWatchPolicyTest {
    @Test fun firstChangeTriggersImmediately() {
        assertTrue(shouldTrigger(null, 0L, WATCH_INTERVAL_MS))
    }

    @Test fun changesInsideWindowDoNotTrigger() {
        assertFalse(shouldTrigger(0L, WATCH_INTERVAL_MS - 1, WATCH_INTERVAL_MS))
    }

    @Test fun changeAtEndOfWindowTriggers() {
        assertTrue(shouldTrigger(0L, WATCH_INTERVAL_MS, WATCH_INTERVAL_MS))
    }

    @Test fun changeAfterWindowTriggers() {
        assertTrue(shouldTrigger(0L, WATCH_INTERVAL_MS + 1, WATCH_INTERVAL_MS))
    }

    @Test fun preferenceKeyIsStableAndNonBlank() {
        assertTrue(WATCH_SERVICE_ENABLED.isNotBlank())
        assertEquals("watch_service_enabled", WATCH_SERVICE_ENABLED)
    }
}
