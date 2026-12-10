package cn.shiyi.memory.harness

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import cn.shiyi.memory.core.BertTokenizer
import cn.shiyi.memory.core.ClipPreprocess
import cn.shiyi.memory.core.EmbeddingMath
import cn.shiyi.memory.core.SearchFusion
import java.awt.image.BufferedImage
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.file.Files
import java.time.ZonedDateTime
import java.util.Locale
import javax.imageio.ImageIO

fun main() {
    println("拾忆搜索相关性测量")
    println("JVM 验证台无法运行手机端 OCR，候选正文留空。关键词分仅来自文件名，是保守估计；手机 OCR 文本还会给真正相关的图片加分。")
    println("候选共八张，其中四张标为合成图，由程序生成。")

    val examples = linkedMapOf(
        "蓝色背景的Python教程截图" to "Python 爬虫教程截图.png",
        "老师发的实验安排表" to "机器学习实验安排.png",
        "课表" to "本学期课表.png",
        "风景照片" to "黄昏山谷风景照片.png",
    )
    val queries = examples.keys + listOf(
        "猫咪照片", "红色跑车", "去年的火车票", "做饭的菜谱",
        "海边日落", "足球比赛", "宝宝的第一张照片", "会议纪要文档",
    )
    val models = File("../app/src/main/assets/models")
    val images = File("../../demo_data")
    val tokenizer = BertTokenizer(File(models, "vocab.txt").readLines(Charsets.UTF_8))
    val environment = OrtEnvironment.getEnvironment()
    val temp = Files.createTempDirectory("shiyi-threshold-").toFile()
    try {
        val synthetic = createSyntheticImages(temp)
        val files = examples.values.map { File(images, it) } + synthetic
        val now = ZonedDateTime.now()
        val cosineRows = mutableListOf<String>()

        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            options.setCPUArenaAllocator(false)
            val candidates = environment.createSession(File(models, "clip_vision.onnx").path, options).use { vision ->
                files.map { file ->
                    val image = ImageIO.read(file) ?: error("无法读取图片：${file.name}")
                    val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
                    val values = ClipPreprocess.encode(pixels, image.width, image.height)
                    val size = ClipPreprocess.SIZE.toLong()
                    val vector = OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), longArrayOf(1, 3, size, size))
                        .use { readVector(vision, mapOf("pixel_values" to it)) }
                    SearchFusion.Candidate(file.name, file.name, now.toInstant(), body = "", embedding = vector)
                }
            }
            val syntheticNames = synthetic.map { it.name }.toSet()
            environment.createSession(File(models, "clip_text.onnx").path, options).use { text ->
                for (query in queries) {
                    val vector = encodeQuery(query, tokenizer, environment, text)
                    val results = SearchFusion.search(query, candidates, vector, now = now, limit = 30)
                    val expected = examples[query] ?: "无"
                    println("\n查询「$query」｜期望图片 $expected｜返回 ${results.size} 张")
                    println("名次\t融合分\t语义分\t关键词分\t图片")
                    results.forEachIndexed { index, result ->
                        val name = imageLabel(result.candidate, syntheticNames)
                        println("${index + 1}\t${score(result.score, 3)}\t${score(result.semantic, 6)}\t${score(result.keyword, 6)}\t$name")
                    }
                    val returnedIds = results.map { it.candidate.sourceId }.toSet()
                    for (candidate in candidates.filterNot { it.sourceId in returnedIds }) {
                        println("已过滤\t—\t—\t—\t${imageLabel(candidate, syntheticNames)}")
                    }
                    val cosines = candidates.take(examples.size).map {
                        score(EmbeddingMath.cosine(vector, checkNotNull(it.embedding)), 6)
                    }
                    cosineRows += (listOf(query) + cosines).joinToString("\t")
                }
            }
        }

        println("\n真实示例图片的余弦相似度")
        println((listOf("查询") + examples.values).joinToString("\t"))
        cosineRows.forEach(::println)
    } finally {
        temp.deleteRecursively()
    }
}

private fun createSyntheticImages(directory: File): List<File> {
    val colors = linkedMapOf(
        "干扰图-纯红.png" to 0xff0000,
        "干扰图-纯绿.png" to 0x00ff00,
        "干扰图-纯蓝.png" to 0x0000ff,
        "干扰图-灰色渐变.png" to null,
    )
    val size = ClipPreprocess.SIZE
    return colors.map { (name, color) ->
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until size) {
            val gray = x * 255 / (size - 1)
            val pixel = color ?: (gray * 0x010101)
            for (y in 0 until size) image.setRGB(x, y, pixel)
        }
        File(directory, name).also { check(ImageIO.write(image, "png", it)) { "无法写入合成图：$name" } }
    }
}

private fun encodeQuery(
    query: String,
    tokenizer: BertTokenizer,
    environment: OrtEnvironment,
    session: OrtSession,
): FloatArray {
    val encoded = tokenizer.encode(query)
    // 沿用验证台的单句编码方式，去掉尾部补位。
    val length = encoded.mask.sum()
    fun tensor(values: IntArray): OnnxTensor {
        val longs = LongArray(length) { values[it].toLong() }
        return OnnxTensor.createTensor(environment, LongBuffer.wrap(longs), longArrayOf(1, length.toLong()))
    }
    return tensor(encoded.ids).use { ids ->
        tensor(encoded.mask).use { mask ->
            tensor(encoded.types).use { types ->
                readVector(session, mapOf("input_ids" to ids, "attention_mask" to mask, "token_type_ids" to types))
            }
        }
    }
}

private fun readVector(session: OrtSession, inputs: Map<String, OnnxTensor>): FloatArray =
    session.run(inputs).use { result ->
        val buffer = (result[0] as OnnxTensor).floatBuffer
        check(buffer.remaining() == 512) { "语义向量长度应为 512" }
        FloatArray(512).also { buffer.get(it) }
    }

private fun score(value: Double, digits: Int): String = String.format(Locale.ROOT, "%.${digits}f", value)

private fun imageLabel(candidate: SearchFusion.Candidate, syntheticNames: Set<String>): String =
    if (candidate.fileName in syntheticNames) "${candidate.fileName}（程序生成的合成图）" else candidate.fileName
