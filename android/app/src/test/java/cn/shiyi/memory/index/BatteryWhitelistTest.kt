package cn.shiyi.memory.index

import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryWhitelistTest {
    @Test
    fun `已加入时显示后台索引状态`() {
        assertEquals("已加入省电白名单，后台索引可正常运行", batteryWhitelistStatus(true))
    }

    @Test
    fun `未加入时提示荣耀后台限制`() {
        assertEquals("未加入白名单，荣耀可能在后台杀掉索引", batteryWhitelistStatus(false))
    }
}
