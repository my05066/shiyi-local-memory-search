package cn.shiyi.memory.harness

import cn.shiyi.memory.core.DecodePlan
import java.awt.Color
import java.awt.image.BufferedImage
import java.lang.ref.Reference
import java.nio.file.Files
import javax.imageio.ImageIO

private const val MIB = 1024 * 1024

fun main() {
    val viewerLimit = 2160
    val limits = DecodePlan.fallbackLimits()
    check(limits == listOf(1600, 1080, 720)) { "降档顺序不正确" }
    val target = minOf(viewerLimit, limits.first())

    var oldSampleSize = 1
    while (8000 / (oldSampleSize * 2) >= viewerLimit) {
        oldSampleSize *= 2
    }
    val oldWidth = 8000 / oldSampleSize
    val oldHeight = 6000 / oldSampleSize
    println("旧算法照片采样：${oldSampleSize} 倍，${oldWidth}×${oldHeight}")

    val newPixels = verifyImage("大幅照片", 8000, 6000, target, 1000, 750)
    verifyImage("长截图", 1080, 12000, target, 135, 1500)

    val oldPixels = oldWidth * oldHeight
    println("旧尺寸单份：4 字节/像素为 ${oldPixels * 4} B，2 字节/像素为 ${oldPixels * 2} B")
    println("新尺寸单份：4 字节/像素为 ${newPixels * 4} B，2 字节/像素为 ${newPixels * 2} B")
    verifyMemoryPressure(oldPixels * 4, newPixels * 2)
}

private fun verifyMemoryPressure(oldBytes: Int, newBytes: Int) {
    val reserved = ByteArray(185 * MIB)
    val maxHeap = Runtime.getRuntime().maxMemory()
    println("最大堆 ${maxHeap} B，预占 ${reserved.size} B")
    // 用旧采样尺寸估算解码、缩放和旋转三份同时存活的峰值。
    var oldAllocated = 0
    val oldOverflow = try {
        val copies = Array(3) {
            ByteArray(oldBytes).also { oldAllocated += it.size }
        }
        Reference.reachabilityFence(copies)
        false
    } catch (_: OutOfMemoryError) {
        true
    }
    val oldResult = if (oldOverflow) "发生 OutOfMemoryError" else "分配成功"
    println("旧算法三份：计划 ${3 * oldBytes} B，实际成功分配 ${oldAllocated} B，$oldResult")

    val newBitmap = ByteArray(newBytes)
    println("新算法单份：实际成功分配 ${newBitmap.size} B，未溢出")
    // 保持预占数组存活，直到两次分配都已完成。
    Reference.reachabilityFence(reserved)
}

private fun verifyImage(
    name: String,
    width: Int,
    height: Int,
    target: Int,
    expectedWidth: Int,
    expectedHeight: Int,
): Int {
    val sampleSize = DecodePlan.sampleSizeFor(maxOf(width, height), target)
    val file = Files.createTempFile("shiyi-decode-", ".jpg")
    try {
        writeTestImage(file.toFile(), width, height)
        val input = checkNotNull(ImageIO.createImageInputStream(file.toFile())) { "无法打开测试图" }
        input.use {
            val readers = ImageIO.getImageReaders(input)
            check(readers.hasNext()) { "无法识别测试图格式" }
            val reader = readers.next()
            try {
                reader.input = input
                val options = reader.defaultReadParam.apply {
                    setSourceSubsampling(sampleSize, sampleSize, 0, 0)
                }
                val decoded = checkNotNull(reader.read(0, options)) { "测试图解码失败" }
                try {
                    check(decoded.width == expectedWidth && decoded.height == expectedHeight) {
                        "采样尺寸不符：${decoded.width}×${decoded.height}"
                    }
                    check(maxOf(decoded.width, decoded.height) <= target) { "采样后边长超过目标值" }
                    println("新算法$name：${width}×${height}，${sampleSize} 倍采样，${decoded.width}×${decoded.height}，解码通过")
                    return decoded.width * decoded.height
                } finally {
                    decoded.flush()
                }
            } finally {
                reader.dispose()
            }
        }
    } finally {
        Files.deleteIfExists(file)
    }
}

private fun writeTestImage(file: java.io.File, width: Int, height: Int) {
    val image = BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR)
    try {
        val graphics = image.createGraphics()
        try {
            graphics.color = Color(60, 120, 180)
            graphics.fillRect(0, 0, width, height)
            graphics.color = Color(230, 180, 70)
            graphics.fillOval(width / 4, height / 4, width / 2, height / 2)
        } finally {
            graphics.dispose()
        }
        check(ImageIO.write(image, "jpeg", file)) { "无法生成测试图" }
    } finally {
        image.flush()
    }
}
