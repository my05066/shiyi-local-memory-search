package cn.shiyi.memory.index

internal const val WATCH_SERVICE_ENABLED = "watch_service_enabled"
internal const val WATCH_INTERVAL_MS = 30_000L

internal fun shouldTrigger(lastTriggerMs: Long?, nowMs: Long, intervalMs: Long): Boolean =
    lastTriggerMs == null || nowMs - lastTriggerMs >= intervalMs
