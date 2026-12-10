package cn.shiyi.memory.index

import org.junit.Assert.assertEquals
import org.junit.Test

class IndexScheduleTest {
    @Test
    fun `定期索引每小时请求一次`() {
        assertEquals(1L, IndexSchedule.PERIODIC_INTERVAL_HOURS)
    }

    @Test
    fun `定期索引首次延迟十五分钟`() {
        assertEquals(15L, IndexSchedule.PERIODIC_INITIAL_DELAY_MINUTES)
    }
}
