package cn.shiyi.memory.index

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class IndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val failures = MediaIndexer(applicationContext).scan {
                setProgress(workDataOf("total" to it.total, "done" to it.completed, "name" to it.name.take(180)))
            }
            Result.success(workDataOf("skipped" to failures))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.failure(workDataOf("message" to "索引暂未完成，可以稍后重试。"))
        }
    }
}

object IndexSchedule {
    const val ONCE = "相册即时索引"
    const val PERIODIC = "相册定期索引"
    const val MANUAL = "相册手动索引"
    const val PERIODIC_INTERVAL_HOURS = 1L
    const val PERIODIC_INITIAL_DELAY_MINUTES = 15L
    private val battery = Constraints.Builder().setRequiresBatteryNotLow(true).build()

    // 手动请求单独排队，升级前留下的自动任务可能仍有电量限制。
    fun scheduleImmediate(context: Context) = WorkManager.getInstance(context)
        .enqueueUniqueWork(MANUAL, ExistingWorkPolicy.APPEND_OR_REPLACE, immediateRequest())

    private fun immediateRequest() = if (android.os.Build.VERSION.SDK_INT >= 31) {
        try {
            OneTimeWorkRequestBuilder<IndexWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        } catch (_: IllegalArgumentException) {
            OneTimeWorkRequestBuilder<IndexWorker>().build()
        }
    } else OneTimeWorkRequestBuilder<IndexWorker>().build()

    fun scheduleAll(context: Context, afterGrant: Boolean = false) {
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniqueWork(ONCE, if (afterGrant) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
            immediateRequest())
        manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<IndexWorker>(PERIODIC_INTERVAL_HOURS, TimeUnit.HOURS)
                .setConstraints(battery)
                .setInitialDelay(PERIODIC_INITIAL_DELAY_MINUTES, TimeUnit.MINUTES).build())
    }
}
