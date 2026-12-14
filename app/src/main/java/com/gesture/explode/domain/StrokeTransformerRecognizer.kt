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
import kotlin.math.sqrt

/**
 * Pure-Kotlin, zero-JNI online stroke trajectory recognizer implementing the 3-layer
 * Pre-Norm `StrokeTransformer` architecture (derived from MIT-licensed `ximeiorg/ochwpro`),
 * with classification head sliced strictly to the 62 ASCII alphanumeric classes (`0-9`, `A-Z`, `a-z`)
 * and folded into 36 case-insensitive classes (`0-9`, `a-z`).
 */
class StrokeTransformerRecognizer private constructor(
    private val weights: Weights
) {
    private class LayerWeights(
        val norm1W: FloatArray,
        val norm1B: FloatArray,
        val inProjW: FloatArray,
        val inProjB: FloatArray,
        val outProjW: FloatArray,
        val outProjB: FloatArray,
        val norm2W: FloatArray,
        val norm2B: FloatArray,
        val linear1W: FloatArray,
        val linear1B: FloatArray,
        val linear2W: FloatArray,
        val linear2B: FloatArray
    )

    private class Weights(
        val inputProjW: FloatArray,
        val inputProjB: FloatArray,
        val clsToken: FloatArray,
        val posEmbed: FloatArray,
        val layers: Array<LayerWeights>,
        val normW: FloatArray,
        val normB: FloatArray,
        val cls1W: FloatArray,
        val cls1B: FloatArray,
        val cls4W: FloatArray,
        val cls4B: FloatArray
    )

    private val inferLock = Any()

    // Pre-allocated scratch buffers so forward passes perform zero heap allocations
    private val resampledX = FloatArray(MAX_SEQ * 2)
    private val resampledY = FloatArray(MAX_SEQ * 2)
    private val resampledPen = FloatArray(MAX_SEQ * 2)
    private val seqFeatures = FloatArray(MAX_SEQ * 5)

    private val hBuf = FloatArray(MAX_POS_LEN * D_MODEL)
    private val normBuf = FloatArray(MAX_POS_LEN * D_MODEL)
    private val qkvBuf = FloatArray(MAX_POS_LEN * 3 * D_MODEL)
    private val attnOutBuf = FloatArray(MAX_POS_LEN * D_MODEL)
    private val attnScores = FloatArray(MAX_POS_LEN)
    private val ff1Buf = FloatArray(D_FF)
    private val clsOutBuf = FloatArray(D_MODEL)
    private val clsHiddenBuf = FloatArray(D_CLS_HIDDEN)
    private val logits62 = FloatArray(NUM_CLASSES_62)
    private val probs62 = FloatArray(NUM_CLASSES_62)

    fun predictProbs36(strokes: List<List<StrokePoint>>, outProbs36: FloatArray) {
        outProbs36.fill(0f)
        if (strokes.isEmpty()) return

        synchronized(inferLock) {
            val seqLen = preprocessToSequenceLocked(strokes)
            if (seqLen <= 0) return

            val totalTokens = seqLen + 1 // [CLS] + seqLen
            val d = D_MODEL
            val pe = weights.posEmbed

            // Token 0: [CLS] + posEmbed[0]
            val clsTok = weights.clsToken
            for (j in 0 until d) {
                hBuf[j] = clsTok[j] + pe[j]
            }

            // Tokens 1..seqLen: Linear(5 -> 192) + posEmbed[t]
            val ipW = weights.inputProjW
            val ipB = weights.inputProjB
            for (s in 0 until seqLen) {
                val featOff = s * 5
                val f0 = seqFeatures[featOff]
                val f1 = seqFeatures[featOff + 1]
                val f2 = seqFeatures[featOff + 2]
                val f3 = seqFeatures[featOff + 3]
                val f4 = seqFeatures[featOff + 4]
                val dstOff = (s + 1) * d
                for (o in 0 until d) {
                    val wOff = o * 5
                    hBuf[dstOff + o] = ipB[o] +
                        ipW[wOff] * f0 +
                        ipW[wOff + 1] * f1 +
                        ipW[wOff + 2] * f2 +
                        ipW[wOff + 3] * f3 +
                        ipW[wOff + 4] * f4 +
                        pe[dstOff + o]
                }
            }

            // 3 Pre-Norm Transformer Encoder layers
            for (lyrIdx in 0 until N_LAYERS) {
                val lyr = weights.layers[lyrIdx]

                // 1) Pre-Norm 1 + QKV projection
                for (t in 0 until totalTokens) {
                    val tOff = t * d
                    layerNormSlice(hBuf, tOff, d, lyr.norm1W, lyr.norm1B, normBuf, tOff)
                    linearSlice(normBuf, tOff, d, lyr.inProjW, lyr.inProjB, 3 * d, qkvBuf, t * 3 * d)
                }

                // 2) 4-Head Scaled Dot-Product Self-Attention
                attnOutBuf.fill(0f, 0, totalTokens * d)
                for (hd in 0 until N_HEAD) {
                    val headOff = hd * HEAD_DIM
                    for (ti in 0 until totalTokens) {
                        val qiBase = ti * 3 * d + headOff
                        var maxScore = Float.NEGATIVE_INFINITY
                        for (tj in 0 until totalTokens) {
                            val kjBase = tj * 3 * d + d + headOff
                            var dot = 0f
                            for (k in 0 until HEAD_DIM) {
                                dot += qkvBuf[qiBase + k] * qkvBuf[kjBase + k]
                            }
                            val sc = dot * ATTN_SCALE
                            attnScores[tj] = sc
                            if (sc > maxScore) maxScore = sc
                        }

                        var expSum = 0f
                        for (tj in 0 until totalTokens) {
                            val e = exp((attnScores[tj] - maxScore).toDouble()).toFloat()
                            attnScores[tj] = e
                            expSum += e
                        }
                        val invSum = 1f / expSum.coerceAtLeast(1e-12f)

                        val outBase = ti * d + headOff
                        for (tj in 0 until totalTokens) {
                            val wt = attnScores[tj] * invSum
                            val vjBase = tj * 3 * d + 2 * d + headOff
                            for (k in 0 until HEAD_DIM) {
                                attnOutBuf[outBase + k] += wt * qkvBuf[vjBase + k]
                            }
                        }
                    }
                }

                // 3) Attention output projection + Residual 1
                for (t in 0 until totalTokens) {
                    val tOff = t * d
                    linearAddResidual(attnOutBuf, tOff, d, lyr.outProjW, lyr.outProjB, d, hBuf, tOff)
                }

                // 4) Pre-Norm 2 + FFN (192 -> 384 -> GELU -> 192) + Residual 2
                for (t in 0 until totalTokens) {
                    val tOff = t * d
                    layerNormSlice(hBuf, tOff, d, lyr.norm2W, lyr.norm2B, normBuf, tOff)
                    linearSlice(normBuf, tOff, d, lyr.linear1W, lyr.linear1B, D_FF, ff1Buf, 0)
                    for (k in 0 until D_FF) {
                        ff1Buf[k] = gelu(ff1Buf[k])
                    }
                    linearAddResidual(ff1Buf, 0, D_FF, lyr.linear2W, lyr.linear2B, d, hBuf, tOff)
                }
            }

            // Extract [CLS] at token 0 -> Final LayerNorm -> 2-layer MLP head
            layerNormSlice(hBuf, 0, d, weights.normW, weights.normB, clsOutBuf, 0)
            linearSlice(clsOutBuf, 0, d, weights.cls1W, weights.cls1B, D_CLS_HIDDEN, clsHiddenBuf, 0)
            for (k in 0 until D_CLS_HIDDEN) {
                clsHiddenBuf[k] = gelu(clsHiddenBuf[k])
            }
            linearSlice(clsHiddenBuf, 0, D_CLS_HIDDEN, weights.cls4W, weights.cls4B, NUM_CLASSES_62, logits62, 0)

            var maxLogit = Float.NEGATIVE_INFINITY
            for (c in 0 until NUM_CLASSES_62) {
                if (logits62[c] > maxLogit) maxLogit = logits62[c]
            }
            var expSum = 0f
            for (c in 0 until NUM_CLASSES_62) {
                val e = exp((logits62[c] - maxLogit).toDouble()).toFloat()
                probs62[c] = e
                expSum += e
            }
            val invSum = 1f / expSum.coerceAtLeast(1e-12f)
            for (c in 0 until NUM_CLASSES_62) {
                probs62[c] *= invSum
            }

            // Fold 62 classes ('0'..'9', 'A'..'Z', 'a'..'z') -> 36 classes ('0'..'9', 'a'..'z')
            for (i in 0 until 10) {
                outProbs36[i] = probs62[i]
            }
            for (i in 0 until 26) {
                outProbs36[10 + i] = probs62[10 + i] + probs62[36 + i]
            }
        }
    }

    private fun preprocessToSequenceLocked(strokes: List<List<StrokePoint>>): Int {
        var totalPathLen = 0f
        for (st in strokes) {
            for (i in 1 until st.size) {
                totalPathLen += hypot(st[i].x - st[i - 1].x, st[i].y - st[i - 1].y)
            }
        }

        // Scale-invariant arc-length step targeting ~28-36 points across the character
        val step = (totalPathLen / 28f).coerceAtLeast(1f)
        val rawCap = resampledX.size
        var count = 0

        outer@ for (st in strokes) {
            if (st.isEmpty()) continue
            if (st.size == 1) {
                if (count >= rawCap) break@outer
                resampledX[count] = st[0].x
                resampledY[count] = st[0].y
                resampledPen[count] = 0f
                count++
                continue
            }

            val strokeStartIdx = count
            if (count < rawCap) {
                resampledX[count] = st[0].x
                resampledY[count] = st[0].y
                resampledPen[count] = 1f
                count++
            }
            for (i in 0 until st.size - 1) {
                val x0 = st[i].x
                val y0 = st[i].y
                val x1 = st[i + 1].x
                val y1 = st[i + 1].y
                val dist = hypot(x1 - x0, y1 - y0)
                val segSteps = max(1, (dist / step).roundToInt())
                for (k in 1..segSteps) {
                    if (count >= rawCap) break
                    val t = k.toFloat() / segSteps.toFloat()
                    resampledX[count] = x0 + (x1 - x0) * t
                    resampledY[count] = y0 + (y1 - y0) * t
                    resampledPen[count] = 1f
                    count++
                }
                if (count >= rawCap) break
            }
            if (count > strokeStartIdx) {
                resampledPen[count - 1] = 0f
            }
        }

        if (count == 0) return 0

        // Subsample cleanly if point count exceeds MAX_SEQ (128)
        val finalCount = min(count, MAX_SEQ)
        if (count > MAX_SEQ) {
            for (i in 0 until MAX_SEQ) {
                val srcIdx = ((i.toLong() * (count - 1)) / (MAX_SEQ - 1)).toInt()
                val nextSrcIdx = if (i < MAX_SEQ - 1) {
                    (((i + 1).toLong() * (count - 1)) / (MAX_SEQ - 1)).toInt()
                } else {
                    count
                }
                var penUpInSpan = resampledPen[srcIdx] == 0f
                if (!penUpInSpan) {
                    for (chk in srcIdx until nextSrcIdx) {
                        if (resampledPen[chk] == 0f) {
                            penUpInSpan = true
                            break
                        }
                    }
                }
                resampledX[i] = resampledX[srcIdx]
                resampledY[i] = resampledY[srcIdx]
                resampledPen[i] = if (penUpInSpan) 0f else 1f
            }
            resampledPen[MAX_SEQ - 1] = 0f
        }

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until finalCount) {
            val x = resampledX[i]
            val y = resampledY[i]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }

        val rangeX = max(maxX - minX, 1f)
        val rangeY = max(maxY - minY, 1f)
        var prevX = resampledX[0]
        var prevY = resampledY[0]

        for (i in 0 until finalCount) {
            val x = resampledX[i]
            val y = resampledY[i]
            val base = i * 5
            seqFeatures[base] = (x - minX) / rangeX
            seqFeatures[base + 1] = (y - minY) / rangeY
            seqFeatures[base + 2] = (x - prevX) / rangeX
            seqFeatures[base + 3] = (y - prevY) / rangeY
            seqFeatures[base + 4] = resampledPen[i]
            prevX = x
            prevY = y
        }

        return finalCount
    }

    private fun layerNormSlice(
        inp: FloatArray,
        inOff: Int,
        dim: Int,
        weight: FloatArray,
        bias: FloatArray,
        out: FloatArray,
        outOff: Int
    ) {
        var sum = 0f
        for (i in 0 until dim) {
            sum += inp[inOff + i]
        }
        val mean = sum / dim
        var varSum = 0f
        for (i in 0 until dim) {
            val diff = inp[inOff + i] - mean
            varSum += diff * diff
        }
        val invStd = 1f / sqrt(varSum / dim + 1e-5f)
        for (i in 0 until dim) {
            out[outOff + i] = (inp[inOff + i] - mean) * invStd * weight[i] + bias[i]
        }
    }

    private fun linearSlice(
        inp: FloatArray,
        inOff: Int,
        inDim: Int,
        weight: FloatArray,
        bias: FloatArray,
        outDim: Int,
        out: FloatArray,
        outOff: Int
    ) {
        for (o in 0 until outDim) {
            var acc = bias[o]
            val wBase = o * inDim
            for (i in 0 until inDim) {
                acc += weight[wBase + i] * inp[inOff + i]
            }
            out[outOff + o] = acc
        }
    }

    private fun linearAddResidual(
        inp: FloatArray,
        inOff: Int,
        inDim: Int,
        weight: FloatArray,
        bias: FloatArray,
        outDim: Int,
        residualTarget: FloatArray,
        targetOff: Int
    ) {
        for (o in 0 until outDim) {
            var acc = bias[o]
            val wBase = o * inDim
            for (i in 0 until inDim) {
                acc += weight[wBase + i] * inp[inOff + i]
            }
            residualTarget[targetOff + o] += acc
        }
    }

    private fun gelu(x: Float): Float {
        return 0.5f * x * (1f + erfApprox(x * INV_SQRT2))
    }

    private fun erfApprox(x: Float): Float {
        val sign = if (x < 0f) -1f else 1f
        val ax = abs(x)
        val t = 1f / (1f + 0.3275911f * ax)
        val poly = (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t - 0.284496736f) * t + 0.254829592f) * t
        val y = 1f - poly * exp((-ax * ax).toDouble()).toFloat()
        return sign * y
    }

    companion object {
        private const val MAGIC = 0x52545453 // "STTR"
        private const val FORMAT_VERSION = 1
        private const val MAX_SEQ = 128
        private const val MAX_POS_LEN = 129
        private const val NUM_CLASSES_62 = 62
        private const val D_MODEL = 192
        private const val N_HEAD = 4
        private const val HEAD_DIM = 48
        private const val N_LAYERS = 3
        private const val D_FF = 384
        private const val D_CLS_HIDDEN = 96
        private const val ATTN_SCALE = 0.14433756f // 1 / sqrt(48)
        private const val INV_SQRT2 = 0.70710677f

        fun load(inputStream: InputStream): StrokeTransformerRecognizer {
            val bytes = BufferedInputStream(inputStream).use { it.readBytes() }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            val magic = buf.int
            val version = buf.int
            val maxPos = buf.int
            val numClasses = buf.int
            require(
                magic == MAGIC &&
                    version == FORMAT_VERSION &&
                    maxPos == MAX_POS_LEN &&
                    numClasses == NUM_CLASSES_62
            ) {
                "Invalid stroke_transformer_alnum.bin header: magic=$magic ver=$version maxPos=$maxPos cls=$numClasses"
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

            val inputProjW = readFp16Array(D_MODEL * 5)
            val inputProjB = readFp32Array(D_MODEL)
            val clsToken = readFp32Array(D_MODEL)
            val posEmbed = readFp16Array(MAX_POS_LEN * D_MODEL)

            val layers = Array(N_LAYERS) {
                LayerWeights(
                    norm1W = readFp32Array(D_MODEL),
                    norm1B = readFp32Array(D_MODEL),
                    inProjW = readFp16Array(3 * D_MODEL * D_MODEL),
                    inProjB = readFp32Array(3 * D_MODEL),
                    outProjW = readFp16Array(D_MODEL * D_MODEL),
                    outProjB = readFp32Array(D_MODEL),
                    norm2W = readFp32Array(D_MODEL),
                    norm2B = readFp32Array(D_MODEL),
                    linear1W = readFp16Array(D_FF * D_MODEL),
                    linear1B = readFp32Array(D_FF),
                    linear2W = readFp16Array(D_MODEL * D_FF),
                    linear2B = readFp32Array(D_MODEL)
                )
            }

            val normW = readFp32Array(D_MODEL)
            val normB = readFp32Array(D_MODEL)
            val cls1W = readFp16Array(D_CLS_HIDDEN * D_MODEL)
            val cls1B = readFp32Array(D_CLS_HIDDEN)
            val cls4W = readFp16Array(NUM_CLASSES_62 * D_CLS_HIDDEN)
            val cls4B = readFp32Array(NUM_CLASSES_62)

            return StrokeTransformerRecognizer(
                Weights(
                    inputProjW = inputProjW,
                    inputProjB = inputProjB,
                    clsToken = clsToken,
                    posEmbed = posEmbed,
                    layers = layers,
                    normW = normW,
                    normB = normB,
                    cls1W = cls1W,
                    cls1B = cls1B,
                    cls4W = cls4W,
                    cls4B = cls4B
                )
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
