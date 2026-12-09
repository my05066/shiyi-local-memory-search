package cn.shiyi.memory.model

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.nio.FloatBuffer

internal object LocalModels {
    val environment by lazy { OrtEnvironment.getEnvironment() }

    fun file(context: Context, asset: String): File {
        val target = File(context.filesDir, asset)
        val size = context.assets.openFd(asset).use { it.length }
        if (target.isFile && target.length() == size) return target
        target.parentFile?.mkdirs()
        val staging = File(target.parentFile, target.name + ".tmp")
        context.assets.open(asset).use { input -> staging.outputStream().use { input.copyTo(it) } }
        check(staging.length() == size && staging.renameTo(target)) { "无法保存本地文件" }
        return target
    }

    fun open(context: Context, asset: String): OrtSession =
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            options.setCPUArenaAllocator(false)
            environment.createSession(file(context, asset).absolutePath, options)
        }

    data class Output(val values: FloatArray, val shape: LongArray)

    fun floats(session: OrtSession, values: FloatArray, vararg shape: Long): Output =
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), shape).use {
            run(session, mapOf(session.inputNames.single() to it))
        }

    fun run(session: OrtSession, inputs: Map<String, OnnxTensor>): Output =
        session.run(inputs).use { results ->
            val tensor = results[0] as OnnxTensor
            val buffer = tensor.floatBuffer
            Output(FloatArray(buffer.remaining()).also { buffer.get(it) }, tensor.info.shape)
        }
}
