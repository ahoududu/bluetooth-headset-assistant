package com.bha.assistant.util

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap

/**
 * 零三方依赖的纯 Kotlin 标准 ISO/IEC 18004 二维码矩阵生成器（Byte 模式，ECC-L，支持 Version 2..4，最多 78 字节 URL）：
 * 用于生成局域网网页控制台 `http://192.168.x.x:49188/` 的可扫描二维码，手机/电脑扫码即控。
 */
object QrCodeGenerator {

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val dataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val alignCenter: Int
    )

    // 均采用 single-block ECC-L 规格，确保规范简洁零查表误差
    private val VERSION_SPECS = listOf(
        VersionSpec(version = 2, size = 25, dataCodewords = 34, ecCodewordsPerBlock = 10, alignCenter = 18),
        VersionSpec(version = 3, size = 29, dataCodewords = 55, ecCodewordsPerBlock = 15, alignCenter = 22),
        VersionSpec(version = 4, size = 33, dataCodewords = 80, ecCodewordsPerBlock = 20, alignCenter = 26)
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    const val MAX_BYTE_LENGTH = 78

    fun canEncode(text: String): Boolean =
        text.toByteArray(Charsets.UTF_8).size <= MAX_BYTE_LENGTH

    fun encodeMatrix(text: String): Array<BooleanArray> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTE_LENGTH) {
            "二维码容量超限（${bytes.size} > $MAX_BYTE_LENGTH 字节）"
        }
        val spec = VERSION_SPECS.firstOrNull { bytes.size + 2 <= it.dataCodewords }
            ?: VERSION_SPECS.last()
        val payloadBytes = bytes

        val bitBuf = ArrayList<Int>(spec.dataCodewords * 8)
        fun pushBits(value: Int, width: Int) {
            for (shift in width - 1 downTo 0) {
                bitBuf += (value ushr shift) and 1
            }
        }

        // Byte mode indicator (0100) + 8-bit length + UTF-8 data
        pushBits(0b0100, 4)
        pushBits(payloadBytes.size, 8)
        for (b in payloadBytes) pushBits(b.toInt() and 0xFF, 8)

        val capBits = spec.dataCodewords * 8
        val termBits = minOf(4, capBits - bitBuf.size)
        repeat(termBits) { bitBuf += 0 }
        while (bitBuf.size % 8 != 0) bitBuf += 0

        val dataCodewords = IntArray(spec.dataCodewords)
        var byteIdx = 0
        while (byteIdx * 8 < bitBuf.size && byteIdx < dataCodewords.size) {
            var v = 0
            for (k in 0 until 8) {
                v = (v shl 1) or bitBuf[byteIdx * 8 + k]
            }
            dataCodewords[byteIdx++] = v
        }
        var padToggle = true
        while (byteIdx < dataCodewords.size) {
            dataCodewords[byteIdx++] = if (padToggle) 0xEC else 0x11
            padToggle = !padToggle
        }

        val ecc = computeReedSolomon(dataCodewords, spec.ecCodewordsPerBlock)
        val allCodewords = IntArray(dataCodewords.size + ecc.size)
        System.arraycopy(dataCodewords, 0, allCodewords, 0, dataCodewords.size)
        System.arraycopy(ecc, 0, allCodewords, dataCodewords.size, ecc.size)

        val n = spec.size
        val modules = Array(n) { BooleanArray(n) }
        val isFunction = Array(n) { BooleanArray(n) }

        placeFinderPattern(modules, isFunction, 0, 0)
        placeFinderPattern(modules, isFunction, n - 7, 0)
        placeFinderPattern(modules, isFunction, 0, n - 7)
        placeAlignmentPattern(modules, isFunction, spec.alignCenter, spec.alignCenter)
        placeTimingAndDarkModule(modules, isFunction, n)
        reserveFormatAreas(isFunction, n)
        placeDataBits(modules, isFunction, allCodewords, n)

        // 使用 Mask 0 ((r + c) % 2 == 0)，简化结构并始终与格式串对齐
        val maskId = 0
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!isFunction[r][c] && ((r + c) and 1) == 0) {
                    modules[r][c] = !modules[r][c]
                }
            }
        }
        writeFormatInfo(modules, n, eccLevelBits = 0b01 /* ECC-L */, maskId = maskId)
        return modules
    }

    fun renderBitmap(text: String, sizePx: Int = 360): Bitmap {
        val matrix = encodeMatrix(text)
        val n = matrix.size
        val quiet = 2
        val total = n + quiet * 2
        val cell = (sizePx / total).coerceAtLeast(4)
        val bmpSize = total * cell
        val bmp = createBitmap(bmpSize, bmpSize, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(bmpSize * bmpSize) { Color.WHITE }
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!matrix[r][c]) continue
                val startY = (r + quiet) * cell
                val startX = (c + quiet) * cell
                for (dy in 0 until cell) {
                    val rowOff = (startY + dy) * bmpSize
                    for (dx in 0 until cell) {
                        pixels[rowOff + startX + dx] = Color.BLACK
                    }
                }
            }
        }
        bmp.setPixels(pixels, 0, bmpSize, 0, 0, bmpSize, bmpSize)
        return bmp
    }

    private fun computeReedSolomon(data: IntArray, ecLen: Int): IntArray {
        var gen = intArrayOf(1)
        for (i in 0 until ecLen) {
            val next = IntArray(gen.size + 1)
            val root = GF_EXP[i]
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor gfMul(gen[j], root)
            }
            gen = next
        }
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            for (j in 0 until ecLen) {
                rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return rem
    }

    private fun placeFinderPattern(mod: Array<BooleanArray>, fn: Array<BooleanArray>, row: Int, col: Int) {
        val n = mod.size
        for (dy in -1..7) {
            for (dx in -1..7) {
                val r = row + dy
                val c = col + dx
                if (r !in 0 until n || c !in 0 until n) continue
                val inBox = dy in 0..6 && dx in 0..6
                val dist = maxOf(kotlin.math.abs(dy - 3), kotlin.math.abs(dx - 3))
                mod[r][c] = inBox && dist != 2
                fn[r][c] = true
            }
        }
    }

    private fun placeAlignmentPattern(mod: Array<BooleanArray>, fn: Array<BooleanArray>, row: Int, col: Int) {
        for (dy in -2..2) {
            for (dx in -2..2) {
                val r = row + dy
                val c = col + dx
                val dist = maxOf(kotlin.math.abs(dy), kotlin.math.abs(dx))
                mod[r][c] = dist != 1
                fn[r][c] = true
            }
        }
    }

    private fun placeTimingAndDarkModule(mod: Array<BooleanArray>, fn: Array<BooleanArray>, n: Int) {
        for (i in 8 until n - 8) {
            val dark = (i and 1) == 0
            if (!fn[6][i]) {
                mod[6][i] = dark
                fn[6][i] = true
            }
            if (!fn[i][6]) {
                mod[i][6] = dark
                fn[i][6] = true
            }
        }
        mod[n - 8][8] = true
        fn[n - 8][8] = true
    }

    private fun reserveFormatAreas(fn: Array<BooleanArray>, n: Int) {
        for (i in 0..8) {
            fn[8][i] = true
            fn[i][8] = true
        }
        for (i in n - 8 until n) {
            fn[8][i] = true
            fn[i][8] = true
        }
    }

    private fun placeDataBits(
        mod: Array<BooleanArray>,
        fn: Array<BooleanArray>,
        codewords: IntArray,
        n: Int
    ) {
        val totalBits = codewords.size * 8
        var bitIdx = 0
        var up = true
        var rightCol = n - 1
        while (rightCol >= 1) {
            if (rightCol == 6) rightCol = 5
            for (step in 0 until n) {
                val r = if (up) n - 1 - step else step
                for (dc in 0..1) {
                    val c = rightCol - dc
                    if (c < 0 || fn[r][c]) continue
                    val bit = if (bitIdx < totalBits) {
                        ((codewords[bitIdx ushr 3] ushr (7 - (bitIdx and 7))) and 1) == 1
                    } else false
                    mod[r][c] = bit
                    bitIdx++
                }
            }
            up = !up
            rightCol -= 2
        }
    }

    private fun writeFormatInfo(mod: Array<BooleanArray>, n: Int, eccLevelBits: Int, maskId: Int) {
        val data = (eccLevelBits shl 3) or (maskId and 0x7)
        var rem = data
        repeat(10) { rem = (rem shl 1) xor (((rem ushr 9) and 1) * 0x537) }
        val bits = ((data shl 10) or rem) xor 0x5412

        for (i in 0..5) setFmtBit(mod, 8, i, ((bits ushr i) and 1) == 1)
        setFmtBit(mod, 8, 7, ((bits ushr 6) and 1) == 1)
        setFmtBit(mod, 8, 8, ((bits ushr 7) and 1) == 1)
        setFmtBit(mod, 7, 8, ((bits ushr 8) and 1) == 1)
        for (i in 9..14) setFmtBit(mod, 14 - i, 8, ((bits ushr i) and 1) == 1)

        for (i in 0..6) setFmtBit(mod, n - 1 - i, 8, ((bits ushr i) and 1) == 1)
        for (i in 7..14) setFmtBit(mod, 8, n - 15 + i, ((bits ushr i) and 1) == 1)
        mod[n - 8][8] = true
    }

    private fun setFmtBit(mod: Array<BooleanArray>, r: Int, c: Int, v: Boolean) {
        mod[r][c] = v
    }
}
