package cn.shiyi.memory.harness

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import cn.shiyi.memory.core.BertTokenizer
import cn.shiyi.memory.core.ClipPreprocess
import cn.shiyi.memory.core.EmbeddingMath
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import javax.imageio.ImageIO

private val examples = linkedMapOf(
    "蓝色背景的Python教程截图" to "Python 爬虫教程截图.png",
    "老师发的实验安排表" to "机器学习实验安排.png",
    "课表" to "本学期课表.png",
    "风景照片" to "黄昏山谷风景照片.png",
)

fun main(args: Array<String>) {
    val models = File(args.getOrElse(0) { "../app/src/main/assets/models" })
    val images = File(args.getOrElse(1) { "../../demo_data" })
    val tokenizer = BertTokenizer(File(models, "vocab.txt").readLines(Charsets.UTF_8))
    val environment = OrtEnvironment.getEnvironment()
    OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        options.setCPUArenaAllocator(false)
        val vectors = environment.createSession(File(models, "clip_vision.onnx").path, options).use { vision ->
            examples.values.associateWith { name ->
                val image = ImageIO.read(File(images, name)) ?: error("无法读取图像：$name")
                val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
                val values = ClipPreprocess.encode(pixels, image.width, image.height)
                val size = ClipPreprocess.SIZE.toLong()
                OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), longArrayOf(1, 3, size, size))
                    .use { infer(vision, mapOf("pixel_values" to it)) }
            }
        }
        val failures = mutableListOf<String>()
        environment.createSession(File(models, "clip_text.onnx").path, options).use { text ->
            for ((query, expected) in examples) {
                val encoded = tokenizer.encode(query)
                // 省去尾部补位，使用与桌面版单句查询相同的有效长度。
                val length = encoded.mask.sum()
                fun tensor(values: IntArray): OnnxTensor {
                    val longs = LongArray(length) { values[it].toLong() }
                    return OnnxTensor.createTensor(environment, LongBuffer.wrap(longs), longArrayOf(1, length.toLong()))
                }
                val vector = tensor(encoded.ids).use { ids ->
                    tensor(encoded.mask).use { mask ->
                        tensor(encoded.types).use { types ->
                            infer(text, mapOf("input_ids" to ids, "attention_mask" to mask, "token_type_ids" to types))
                        }
                    }
                }
                val ranked = vectors.map { (name, image) -> name to EmbeddingMath.cosine(vector, image) }
                    .sortedByDescending { it.second }
                println("查询「$query」")
                ranked.forEachIndexed { index, (name, score) ->
                    println(String.format(Locale.ROOT, "  %d. %s  %.6f", index + 1, name, score))
                }
                val expectedRank = ranked.indexOfFirst { it.first == expected } + 1
                println("  期望图片第 ${expectedRank} 名")
                if (expectedRank !in 1..3) failures += "$query → $expected"
            }
        }
        check(failures.isEmpty()) { "期望图片未进入前三名：${failures.joinToString("，")}" }
        println("四句查询的期望图片均进入前三名。")
    }
}

private fun infer(session: OrtSession, inputs: Map<String, OnnxTensor>): FloatArray =
    session.run(inputs).use { result ->
        val buffer = (result[0] as OnnxTensor).floatBuffer
        check(buffer.remaining() == 512) { "语义向量长度应为 512" }
        FloatArray(512).also { buffer.get(it) }
    }
