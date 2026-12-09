package cn.shiyi.memory.model

import ai.onnxruntime.OnnxTensor
import android.content.Context
import cn.shiyi.memory.core.BertTokenizer
import cn.shiyi.memory.core.ClipPreprocess
import cn.shiyi.memory.core.EmbeddingMath
import java.nio.LongBuffer

class ClipEncoder private constructor(context: Context) {
    private val tokenizer = BertTokenizer(LocalModels.file(context, "models/vocab.txt").readLines())
    private val vision = LocalModels.open(context, "models/clip_vision.onnx")
    private val text = try {
        LocalModels.open(context, "models/clip_text.onnx")
    } catch (failure: Exception) {
        vision.close()
        throw failure
    }

    fun encodeImage(pixels: IntArray, w: Int, h: Int): FloatArray {
        val size = ClipPreprocess.SIZE.toLong()
        return normalize(LocalModels.floats(vision, ClipPreprocess.encode(pixels, w, h), 1, 3, size, size))
    }

    fun encodeText(query: String): FloatArray {
        val encoded = tokenizer.encode(query, maxLength = 64)
        val length = encoded.mask.sum()
        fun tensor(values: IntArray) = OnnxTensor.createTensor(
            LocalModels.environment, LongBuffer.wrap(LongArray(length) { values[it].toLong() }),
            longArrayOf(1, length.toLong())
        )
        return tensor(encoded.ids).use { ids ->
            tensor(encoded.mask).use { mask ->
                tensor(encoded.types).use { types ->
                    normalize(LocalModels.run(text, mapOf(
                        "input_ids" to ids, "attention_mask" to mask, "token_type_ids" to types
                    )))
                }
            }
        }
    }

    private fun normalize(output: LocalModels.Output): FloatArray {
        check(output.values.size == 512 && output.values.all { it.isFinite() }) { "语义向量无效" }
        return EmbeddingMath.normalize(output.values)
    }

    companion object {
        private var instance: ClipEncoder? = null

        @Synchronized
        fun get(context: Context): ClipEncoder = instance ?: try {
            ClipEncoder(context.applicationContext).also { instance = it }
        } catch (failure: Exception) {
            throw IllegalStateException("本地语义模型加载失败，请检查剩余存储空间后重试。", failure)
        } catch (failure: LinkageError) {
            throw IllegalStateException("本地语义模型加载失败，当前设备无法运行模型。", failure)
        }
    }
}
