package cn.shiyi.memory

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale

internal object CrashLogStore {
    private const val DIRECTORY = "crash-logs"
    private const val MAX_OLD_FILES = 5
    private val fileName = Regex("""crash-\d{8}-\d{6}\.txt""")
    private val fileTime = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss", Locale.ROOT)
    private val displayTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)

    data class Record(val time: String, val path: String, val text: String)

    @Synchronized
    fun append(context: Context, thread: Thread, failure: Throwable) {
        val now = LocalDateTime.now()
        val directory = File(context.filesDir, DIRECTORY)
        directory.mkdirs()
        val file = File(directory, "crash-${fileTime.format(now)}.txt")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        PrintWriter(FileOutputStream(file, true).bufferedWriter()).use { writer ->
            writer.println("时间：${displayTime.format(now)}")
            writer.println("应用版本：$version")
            writer.println("手机型号：${Build.MODEL}")
            writer.println("Android 版本：${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）")
            writer.println("线程：${thread.name}")
            val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
            writeStack(writer, failure, "", "", seen)
            writer.println()
            if (writer.checkError()) return
        }
        list(directory).filter { it != file }.drop(MAX_OLD_FILES).forEach { it.delete() }
    }

    @Synchronized
    fun latest(context: Context): Record? = try {
        val file = list(File(context.filesDir, DIRECTORY)).firstOrNull()
        file?.let {
            val time = LocalDateTime.parse(it.nameWithoutExtension.removePrefix("crash-"), fileTime)
            Record(displayTime.format(time), "$DIRECTORY/${it.name}", it.readText())
        }
    } catch (_: Exception) {
        null
    }

    private fun list(directory: File): List<File> =
        directory.listFiles { file -> file.isFile && fileName.matches(file.name) }
            .orEmpty()
            .sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })

    private fun writeStack(
        writer: PrintWriter,
        failure: Throwable,
        indent: String,
        label: String,
        seen: MutableSet<Throwable>,
    ) {
        // 异常消息可能含有照片名称或路径，仅记录异常类型和完整调用栈。
        writer.println("$indent$label${failure.javaClass.name}")
        if (!seen.add(failure)) {
            writer.println("$indent\t（异常已列出）")
            return
        }
        failure.stackTrace.forEach { writer.println("$indent\t位于 $it") }
        failure.suppressed.forEach { writeStack(writer, it, "$indent\t", "附带异常：", seen) }
        failure.cause?.let { writeStack(writer, it, indent, "原因：", seen) }
    }
}
