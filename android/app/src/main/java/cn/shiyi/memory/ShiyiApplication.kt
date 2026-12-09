package cn.shiyi.memory

import android.app.Application

class ShiyiApplication : Application() {
    override fun onCreate() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            try {
                CrashLogStore.append(this, thread, failure)
            } catch (_: Throwable) {
                // 记录失败时仍交还系统处理原异常。
            } finally {
                previous?.uncaughtException(thread, failure)
            }
        }
        super.onCreate()
    }
}
