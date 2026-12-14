package com.gesture.explode.domain

import java.io.BufferedInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Zero-permission, purely offline Dual-Stream single-character handwriting recognizer (`0-9`, `a-z`):
 * 1) Online Trajectory Stream (`StrokeTransformerRecognizer`, `assets/stroke_transformer_alnum.bin`)
 *    capturing stroke order, direction, and sequential pen-up/pen-down dynamics.
 * 2) Spatial Visual Stream (`EMNIST Balanced CNN`, `assets/emnist_cnn.bin`) preserving glyph aspect ratio
 *    and ascender/descender proportions, combined with touchscreen geometry priors.
 */
data class StrokePoint(val x: Float, val y: Float, val tMs: Long = 0L)

class OfflineInkRecognizer private constructor(
    private val weights: ModelWeights,
    private val strokeTransformer: StrokeTransformerRecognizer? = null
) {
    private class ModelWeights(
        val c1W: FloatArray,
        val c1B: FloatArray,
        val c2W: FloatArray,
        val c2B: FloatArray,
        val bn1Mul: FloatArray,
        val bn1Add: FloatArray,
        val c3W: FloatArray,
        val c3B: FloatArray,
        val c4W: FloatArray,
        val c4B: FloatArray,
        val bn2Mul: FloatArray,
        val bn2Add: FloatArray,
        val d1Scales: FloatArray,
        val d1Q: ByteArray,
        val d1B: FloatArray,
        val bn3Mul: FloatArray,
        val bn3Add: FloatArray,
        val d2W: FloatArray,
        val d2B: FloatArray
    )

    private val inferLock = Any()

    // Reusable scratch buffers to keep inference allocation-free inside inferLock
    private val bufA = FloatArray(32 * 28 * 28)
    private val bufB = FloatArray(32 * 28 * 28)
    private val bufPool1 = FloatArray(32 * 14 * 14)
    private val bufC = FloatArray(64 * 14 * 14)
    private val bufD = FloatArray(64 * 14 * 14)
    private val bufPool2 = FloatArray(64 * 7 * 7)
    private val bufFlat = FloatArray(3136)
    private val bufHidden = FloatArray(256)
    private val bufLogits = FloatArray(47)
    private val bufProbs = FloatArray(47)
    private val bufTrajProbs36 = FloatArray(36)
    private val bufRaster = FloatArray(784)
    private val bufCentered = FloatArray(784)

    fun recognize(strokes: List<List<StrokePoint>>, maxCandidates: Int = 10): List<String> {
        val nonEmptyStrokes = strokes.filter { it.isNotEmpty() }
        if (nonEmptyStrokes.isEmpty()) return emptyList()

        synchronized(inferLock) {
            rasterizeTo28x28(nonEmptyStrokes, bufRaster, bufCentered)
            forwardCnnLocked(bufCentered, bufProbs)

            // Fold 47 EMNIST Balanced classes -> 36 lowercase alphanumeric classes ('0'..'9', 'a'..'z')
            val scores = FloatArray(36)
            for (i in 0 until 36) {
                val upperIdx = i
                val lowerIdx = LOWER_CLASS_INDEX[i]
                scores[i] = if (lowerIdx >= 0) {
                    val pU = bufProbs[upperIdx]
                    val pL = bufProbs[lowerIdx]
                    max(pU, pL) + 0.15f * min(pU, pL)
                } else {
                    bufProbs[upperIdx]
                }
            }

            // Fuse with Online Trajectory StrokeTransformer stream when available
            val transformer = strokeTransformer
            if (transformer != null) {
                transformer.predictProbs36(nonEmptyStrokes, bufTrajProbs36)
                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                for (st in nonEmptyStrokes) {
                    for (pt in st) {
                        if (pt.x < minX) minX = pt.x
                        if (pt.y < minY) minY = pt.y
                        if (pt.x > maxX) maxX = pt.x
                        if (pt.y > maxY) maxY = pt.y
                    }
                }
                val w = maxX - minX
                val h = maxY - minY
                val span = max(w, h).coerceAtLeast(16f)
                val thinness = min(w, h) / span
                // Narrow 1D strokes (e.g. '1', 'l', 'i') rely more on aspect-preserving CNN
                val trajWeight = if (thinness < 0.22f) 0.25f else 0.56f
                val cnnWeight = 1f - trajWeight
                for (i in 0 until 36) {
                    scores[i] = cnnWeight * scores[i] + trajWeight * bufTrajProbs36[i]
                }
            }

            applyOnlineStrokePriors(nonEmptyStrokes, scores)

            val indices = Array(36) { it }
            indices.sortByDescending { scores[it] }
            val result = ArrayList<String>(maxCandidates.coerceAtMost(36))
            for (k in 0 until min(maxCandidates, 36)) {
                result.add(TARGET_CHARS[indices[k]].toString())
            }
            return result
        }
    }

    private fun rasterizeTo28x28(
        strokes: List<List<StrokePoint>>,
        rawOut: FloatArray,
        centeredOut: FloatArray
    ) {
        rawOut.fill(0f)
        centeredOut.fill(0f)

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (stroke in strokes) {
            for (pt in stroke) {
                if (pt.x < minX) minX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.x > maxX) maxX = pt.x
                if (pt.y > maxY) maxY = pt.y
            }
        }

        val w = maxX - minX
        val h = maxY - minY
        val span = max(w, h).coerceAtLeast(16f)
        val scale = 20f / span
        val cxSrc = (minX + maxX) * 0.5f
        val cySrc = (minY + maxY) * 0.5f

        for (stroke in strokes) {
            if (stroke.size == 1) {
                val px = (stroke[0].x - cxSrc) * scale + 14f
                val py = (stroke[0].y - cySrc) * scale + 14f
                drawSegment(rawOut, px, py, px, py)
            } else {
                for (i in 0 until stroke.size - 1) {
                    val x0 = (stroke[i].x - cxSrc) * scale + 14f
                    val y0 = (stroke[i].y - cySrc) * scale + 14f
                    val x1 = (stroke[i + 1].x - cxSrc) * scale + 14f
                    val y1 = (stroke[i + 1].y - cySrc) * scale + 14f
                    drawSegment(rawOut, x0, y0, x1, y1)
                }
            }
        }

        // Center by brightness-weighted center of mass (MNIST/EMNIST convention)
        var mass = 0f
        var sumX = 0f
        var sumY = 0f
        var minPxX = 27
        var maxPxX = 0
        var minPxY = 27
        var maxPxY = 0
        for (y in 0 until 28) {
            val rowOff = y * 28
            for (x in 0 until 28) {
                val v = rawOut[rowOff + x]
                if (v > 0.01f) {
                    mass += v
                    sumX += x * v
                    sumY += y * v
                    if (x < minPxX) minPxX = x
                    if (x > maxPxX) maxPxX = x
                    if (y < minPxY) minPxY = y
                    if (y > maxPxY) maxPxY = y
                }
            }
        }

        if (mass <= 0f) {
            rawOut.copyInto(centeredOut)
            return
        }

        val comX = sumX / mass
        val comY = sumY / mass
        var shiftX = (13.5f - comX).roundToInt()
        var shiftY = (13.5f - comY).roundToInt()

        // Clamp shift so glyphs don't get clipped off the 28x28 border
        shiftX = shiftX.coerceIn(1 - minPxX, 26 - maxPxX)
        shiftY = shiftY.coerceIn(1 - minPxY, 26 - maxPxY)

        for (y in 0 until 28) {
            val dstY = y + shiftY
            if (dstY !in 0 until 28) continue
            val srcRow = y * 28
            val dstRow = dstY * 28
            for (x in 0 until 28) {
                val dstX = x + shiftX
                if (dstX in 0 until 28) {
                    centeredOut[dstRow + dstX] = rawOut[srcRow + x]
                }
            }
        }
    }

    private fun drawSegment(
        buf: FloatArray,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float
    ) {
        val minPx = max(0, (min(x0, x1) - 3f).toInt())
        val maxPx = min(27, (max(x0, x1) + 3f).toInt())
        val minPy = max(0, (min(y0, y1) - 3f).toInt())
        val maxPy = min(27, (max(y0, y1) + 3f).toInt())

        val dx = x1 - x0
        val dy = y1 - y0
        val len2 = dx * dx + dy * dy
        val solidR = 1.25f
        val fadeR = 2.05f
        val invFadeSpan = 1f / (fadeR - solidR)

        for (py in minPy..maxPy) {
            val rowOff = py * 28
            for (px in minPx..maxPx) {
                val d = if (len2 < 1e-4f) {
                    hypot(px - x0, py - y0)
                } else {
                    val t = (((px - x0) * dx + (py - y0) * dy) / len2).coerceIn(0f, 1f)
                    hypot(px - (x0 + t * dx), py - (y0 + t * dy))
                }
                if (d < fadeR) {
                    val alpha = if (d <= solidR) 1f else (fadeR - d) * invFadeSpan
                    val idx = rowOff + px
                    if (alpha > buf[idx]) {
                        buf[idx] = alpha
                    }
                }
            }
        }
    }

    private fun forwardCnnLocked(input28x28: FloatArray, outProbs: FloatArray) {
        // Block 1: Conv(1->32) + ReLU -> Conv(32->32) + ReLU -> BN1 -> MaxPool(2x2)
        conv2dRelu(input28x28, 1, 28, 28, weights.c1W, weights.c1B, 32, bufA)
        conv2dRelu(bufA, 32, 28, 28, weights.c2W, weights.c2B, 32, bufB)
        applyChannelAffine(bufB, 32, 784, weights.bn1Mul, weights.bn1Add)
        maxPool2x2(bufB, 32, 28, 28, bufPool1)

        // Block 2: Conv(32->64) + ReLU -> Conv(64->64) + ReLU -> BN2 -> MaxPool(2x2)
        conv2dRelu(bufPool1, 32, 14, 14, weights.c3W, weights.c3B, 64, bufC)
        conv2dRelu(bufC, 64, 14, 14, weights.c4W, weights.c4B, 64, bufD)
        applyChannelAffine(bufD, 64, 196, weights.bn2Mul, weights.bn2Add)
        maxPool2x2(bufD, 64, 14, 14, bufPool2)

        // Transpose NCHW [64, 7, 7] -> NHWC [7, 7, 64]
        for (y in 0 until 7) {
            for (x in 0 until 7) {
                val dstBase = (y * 7 + x) * 64
                val srcOff = y * 7 + x
                for (ch in 0 until 64) {
                    bufFlat[dstBase + ch] = bufPool2[ch * 49 + srcOff]
                }
            }
        }

        // Dense 1 (int8 row-quantized) + ReLU + BN3
        val d1Q = weights.d1Q
        val d1Scales = weights.d1Scales
        val d1B = weights.d1B
        val bn3Mul = weights.bn3Mul
        val bn3Add = weights.bn3Add
        for (j in 0 until 256) {
            var sum = 0f
            val base = j * 3136
            var i = 0
            while (i < 3136) {
                sum += bufFlat[i] * d1Q[base + i]
                i++
            }
            var act = sum * d1Scales[j] + d1B[j]
            if (act < 0f) act = 0f
            bufHidden[j] = act * bn3Mul[j] + bn3Add[j]
        }

        // Dense 2 + Softmax
        val d2W = weights.d2W
        val d2B = weights.d2B
        var maxLogit = Float.NEGATIVE_INFINITY
        for (j in 0 until 47) {
            var sum = d2B[j]
            val base = j * 256
            for (i in 0 until 256) {
                sum += bufHidden[i] * d2W[base + i]
            }
            bufLogits[j] = sum
            if (sum > maxLogit) maxLogit = sum
        }

        var expSum = 0f
        for (j in 0 until 47) {
            val e = exp((bufLogits[j] - maxLogit).toDouble()).toFloat()
            outProbs[j] = e
            expSum += e
        }
        val invSum = 1f / expSum.coerceAtLeast(1e-12f)
        for (j in 0 until 47) {
            outProbs[j] *= invSum
        }
    }

    private fun conv2dRelu(
        inp: FloatArray,
        cIn: Int,
        h: Int,
        w: Int,
        weight: FloatArray,
        bias: FloatArray,
        cOut: Int,
        out: FloatArray
    ) {
        val hw = h * w
        for (oc in 0 until cOut) {
            val b = bias[oc]
            val ocWBase = oc * cIn * 9
            val ocOutBase = oc * hw
            out.fill(b, ocOutBase, ocOutBase + hw)

            for (ic in 0 until cIn) {
                val icInBase = ic * hw
                val wBase = ocWBase + ic * 9
                val w00 = weight[wBase]
                val w01 = weight[wBase + 1]
                val w02 = weight[wBase + 2]
                val w10 = weight[wBase + 3]
                val w11 = weight[wBase + 4]
                val w12 = weight[wBase + 5]
                val w20 = weight[wBase + 6]
                val w21 = weight[wBase + 7]
                val w22 = weight[wBase + 8]

                // Interior pixels (zero bounds checks in inner loop)
                for (y in 1 until h - 1) {
                    val rowUp = icInBase + (y - 1) * w
                    val rowMid = icInBase + y * w
                    val rowDn = icInBase + (y + 1) * w
                    val rowOut = ocOutBase + y * w
                    for (x in 1 until w - 1) {
                        out[rowOut + x] +=
                            inp[rowUp + x - 1] * w00 + inp[rowUp + x] * w01 + inp[rowUp + x + 1] * w02 +
                            inp[rowMid + x - 1] * w10 + inp[rowMid + x] * w11 + inp[rowMid + x + 1] * w12 +
                            inp[rowDn + x - 1] * w20 + inp[rowDn + x] * w21 + inp[rowDn + x + 1] * w22
                    }
                }

                // Border rows (y = 0, y = h - 1) and border columns (x = 0, x = w - 1)
                for (y in 0 until h) {
                    val isEdgeY = (y == 0 || y == h - 1)
                    val rowOut = ocOutBase + y * w
                    val xStart = 0
                    val xEnd = w - 1
                    if (isEdgeY) {
                        for (x in xStart..xEnd) {
                            out[rowOut + x] += convPixelChecked(inp, icInBase, h, w, y, x, weight, wBase)
                        }
                    } else {
                        out[rowOut] += convPixelChecked(inp, icInBase, h, w, y, 0, weight, wBase)
                        out[rowOut + w - 1] += convPixelChecked(inp, icInBase, h, w, y, w - 1, weight, wBase)
                    }
                }
            }

            // ReLU activation
            for (k in ocOutBase until ocOutBase + hw) {
                if (out[k] < 0f) out[k] = 0f
            }
        }
    }

    private fun convPixelChecked(
        inp: FloatArray,
        icInBase: Int,
        h: Int,
        w: Int,
        y: Int,
        x: Int,
        weight: FloatArray,
        wBase: Int
    ): Float {
        var acc = 0f
        for (ky in -1..1) {
            val iy = y + ky
            if (iy in 0 until h) {
                val rowIn = icInBase + iy * w
                val rowW = wBase + (ky + 1) * 3
                for (kx in -1..1) {
                    val ix = x + kx
                    if (ix in 0 until w) {
                        acc += inp[rowIn + ix] * weight[rowW + (kx + 1)]
                    }
                }
            }
        }
        return acc
    }

    private fun applyChannelAffine(buf: FloatArray, channels: Int, hw: Int, mul: FloatArray, add: FloatArray) {
        for (ch in 0 until channels) {
            val m = mul[ch]
            val a = add[ch]
            val base = ch * hw
            for (k in base until base + hw) {
                buf[k] = buf[k] * m + a
            }
        }
    }

    private fun maxPool2x2(inp: FloatArray, channels: Int, h: Int, w: Int, out: FloatArray) {
        val nh = h / 2
        val nw = w / 2
        val hw = h * w
        val nhw = nh * nw
        for (ch in 0 until channels) {
            val inBase = ch * hw
            val outBase = ch * nhw
            for (y in 0 until nh) {
                val iy = y * 2
                val r0 = inBase + iy * w
                val r1 = inBase + (iy + 1) * w
                val outRow = outBase + y * nw
                for (x in 0 until nw) {
                    val ix = x * 2
                    val m0 = max(inp[r0 + ix], inp[r0 + ix + 1])
                    val m1 = max(inp[r1 + ix], inp[r1 + ix + 1])
                    out[outRow + x] = max(m0, m1)
                }
            }
        }
    }

    /**
     * Incorporates touchscreen stroke-count & geometry priors so common single-character
     * ambiguities (l/1 vs i/j, 2-stroke i/j, 2-stroke t/f/x/4) resolve reliably.
     */
    private fun applyOnlineStrokePriors(strokes: List<List<StrokePoint>>, scores: FloatArray) {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var totalLen = 0f

        data class StrokeStats(
            val minX: Float,
            val minY: Float,
            val maxX: Float,
            val maxY: Float,
            val width: Float,
            val height: Float,
            val start: StrokePoint,
            val end: StrokePoint
        )

        val stats = strokes.map { s ->
            var sMinX = Float.POSITIVE_INFINITY
            var sMinY = Float.POSITIVE_INFINITY
            var sMaxX = Float.NEGATIVE_INFINITY
            var sMaxY = Float.NEGATIVE_INFINITY
            for (i in s.indices) {
                val p = s[i]
                if (p.x < sMinX) sMinX = p.x
                if (p.y < sMinY) sMinY = p.y
                if (p.x > sMaxX) sMaxX = p.x
                if (p.y > sMaxY) sMaxY = p.y
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
                if (i > 0) totalLen += hypot(p.x - s[i - 1].x, p.y - s[i - 1].y)
            }
            StrokeStats(sMinX, sMinY, sMaxX, sMaxY, sMaxX - sMinX, sMaxY - sMinY, s.first(), s.last())
        }

        val w = maxX - minX
        val h = maxY - minY
        val span = max(w, h).coerceAtLeast(16f)

        // 1. Clean single straight vertical stroke -> strongly favor 'l' and '1'
        if (strokes.size == 1 && w < span * 0.28f && h > span * 0.78f && totalLen < span * 1.38f) {
            scores[charIdx('l')] += 0.35f
            scores[charIdx('1')] += 0.30f
            scores[charIdx('i')] *= 0.65f
            scores[charIdx('j')] *= 0.65f
        }

        // 2. Two-stroke dot + stem -> distinguish 'i' vs 'j' cleanly
        if (strokes.size == 2) {
            val a = stats[0]
            val b = stats[1]
            val aSpan = max(a.width, a.height)
            val bSpan = max(b.width, b.height)
            val (dot, stem) = when {
                aSpan < span * 0.25f && bSpan > span * 0.45f -> a to b
                bSpan < span * 0.25f && aSpan > span * 0.45f -> b to a
                else -> null to null
            }
            if (dot != null && stem != null) {
                val dotCenterY = (dot.minY + dot.maxY) * 0.5f
                if (dotCenterY < stem.minY + stem.height * 0.25f) {
                    val stemCenterX = (stem.minX + stem.maxX) * 0.5f
                    val hooksLeft = stem.end.x < stemCenterX - span * 0.14f && stem.width > span * 0.18f
                    if (hooksLeft) {
                        scores[charIdx('j')] += 0.40f
                        scores[charIdx('i')] += 0.12f
                    } else {
                        scores[charIdx('i')] += 0.45f
                        scores[charIdx('l')] *= 0.65f
                    }
                }
            }
        }
    }

    companion object {
        private const val MAGIC = 0x4E4E4345 // "ECNN" little-endian
        private const val FORMAT_VERSION = 1
        private val TARGET_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".lowercase().toCharArray()
        private val EMNIST_LABELS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabdefghnqrt"

        // Maps 0..35 ('0'..'9', 'a'..'z') to lowercase EMNIST class index 36..46 if distinct, else -1
        private val LOWER_CLASS_INDEX = IntArray(36) { idx ->
            if (idx < 10) -1
            else {
                val ch = ('a' + (idx - 10))
                EMNIST_LABELS.indexOf(ch)
            }
        }

        private fun charIdx(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'z' -> 10 + (c - 'a')
            else -> 0
        }

        fun load(
            inputStream: InputStream,
            transformerStream: InputStream? = null
        ): OfflineInkRecognizer {
            val bytes = BufferedInputStream(inputStream).use { it.readBytes() }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            val magic = buf.int
            val version = buf.int
            require(magic == MAGIC && version == FORMAT_VERSION) {
                "Invalid emnist_cnn.bin header: magic=$magic version=$version"
            }

            fun readFp16Array(count: Int): FloatArray {
                val out = FloatArray(count)
                for (i in 0 until count) {
                    out[i] = halfToFloat(buf.short.toInt() and 0xFFFF)
                }
                return out
            }

            fun readFp32Array(count: Int): FloatArray {
                val out = FloatArray(count)
                for (i in 0 until count) {
                    out[i] = buf.float
                }
                return out
            }

            val c1W = readFp16Array(32 * 1 * 3 * 3)
            val c1B = readFp32Array(32)
            val c2W = readFp16Array(32 * 32 * 3 * 3)
            val c2B = readFp32Array(32)
            val bn1Mul = readFp32Array(32)
            val bn1Add = readFp32Array(32)

            val c3W = readFp16Array(64 * 32 * 3 * 3)
            val c3B = readFp32Array(64)
            val c4W = readFp16Array(64 * 64 * 3 * 3)
            val c4B = readFp32Array(64)
            val bn2Mul = readFp32Array(64)
            val bn2Add = readFp32Array(64)

            val d1Scales = readFp32Array(256)
            val d1Q = ByteArray(256 * 3136)
            buf.get(d1Q)
            val d1B = readFp32Array(256)
            val bn3Mul = readFp32Array(256)
            val bn3Add = readFp32Array(256)

            val d2W = readFp16Array(47 * 256)
            val d2B = readFp32Array(47)

            val transformer = transformerStream?.let { StrokeTransformerRecognizer.load(it) }

            return OfflineInkRecognizer(
                weights = ModelWeights(
                    c1W = c1W, c1B = c1B,
                    c2W = c2W, c2B = c2B,
                    bn1Mul = bn1Mul, bn1Add = bn1Add,
                    c3W = c3W, c3B = c3B,
                    c4W = c4W, c4B = c4B,
                    bn2Mul = bn2Mul, bn2Add = bn2Add,
                    d1Scales = d1Scales, d1Q = d1Q, d1B = d1B,
                    bn3Mul = bn3Mul, bn3Add = bn3Add,
                    d2W = d2W, d2B = d2B
                ),
                strokeTransformer = transformer
            )
        }

        private fun halfToFloat(h: Int): Float {
            val sign = (h and 0x8000) shl 16
            var exp = (h ushr 10) and 0x1F
            var mant = h and 0x3FF
            val bits = when {
                exp == 0 -> {
                    if (mant == 0) {
                        sign
                    } else {
                        exp = 1
                        while ((mant and 0x400) == 0) {
                            mant = mant shl 1
                            exp--
                        }
                        mant = mant and 0x3FF
                        sign or ((exp + 127 - 15) shl 23) or (mant shl 13)
                    }
                }
                exp == 31 -> sign or 0x7F800000 or (mant shl 13)
                else -> sign or ((exp + 127 - 15) shl 23) or (mant shl 13)
            }
            return java.lang.Float.intBitsToFloat(bits)
        }
    }
}
