package com.gesture.explode

import com.gesture.explode.domain.OfflineInkRecognizer
import com.gesture.explode.domain.StrokePoint
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class OfflineInkRecognizerTest {

    companion object {
        private lateinit var recognizer: OfflineInkRecognizer

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            val modelFile = listOf(
                File("src/main/assets/emnist_cnn.bin"),
                File("app/src/main/assets/emnist_cnn.bin")
            ).first { it.exists() }
            recognizer = FileInputStream(modelFile).use { OfflineInkRecognizer.load(it) }
        }
    }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, steps: Int = 16): List<StrokePoint> {
        return (0..steps).map { i ->
            val t = i.toFloat() / steps
            StrokePoint(
                x = 120f + (x0 + (x1 - x0) * t) * 260f,
                y = 200f + (y0 + (y1 - y0) * t) * 260f
            )
        }
    }

    private fun arc(
        cx: Float,
        cy: Float,
        rx: Float,
        ry: Float,
        startDeg: Float,
        endDeg: Float,
        steps: Int = 28
    ): List<StrokePoint> {
        return (0..steps).map { i ->
            val deg = startDeg + (endDeg - startDeg) * (i.toFloat() / steps)
            val rad = deg * (PI / 180.0)
            StrokePoint(
                x = 120f + (cx + rx * cos(rad).toFloat()) * 260f,
                y = 200f + (cy + ry * sin(rad).toFloat()) * 260f
            )
        }
    }

    private fun assertRecognizedInTop(
        expected: String,
        strokes: List<List<StrokePoint>>,
        maxRank: Int = 3
    ) {
        val candidates = recognizer.recognize(strokes, maxCandidates = 10)
        assertTrue(
            "Expected '$expected' in top $maxRank, got $candidates",
            expected in candidates.take(maxRank)
        )
    }

    @Test
    fun recognizesDigits() {
        // 0
        assertRecognizedInTop("0", listOf(arc(0.5f, 0.5f, 0.28f, 0.38f, -90f, 270f)))
        // 3
        val three = arc(0.48f, 0.30f, 0.22f, 0.18f, -150f, 90f) +
            arc(0.48f, 0.70f, 0.24f, 0.20f, -90f, 160f)
        assertRecognizedInTop("3", listOf(three))
        // 4 (2 strokes)
        assertRecognizedInTop(
            "4",
            listOf(
                line(0.55f, 0.15f, 0.20f, 0.62f) + line(0.20f, 0.62f, 0.80f, 0.62f),
                line(0.62f, 0.15f, 0.62f, 0.88f)
            )
        )
        // 7
        assertRecognizedInTop("7", listOf(line(0.20f, 0.15f, 0.80f, 0.15f) + line(0.80f, 0.15f, 0.35f, 0.88f)))
        // 8
        val eight = arc(0.5f, 0.30f, 0.18f, 0.18f, 90f, 450f) +
            arc(0.5f, 0.70f, 0.22f, 0.20f, -90f, 270f)
        assertRecognizedInTop("8", listOf(eight))
    }

    @Test
    fun recognizesLettersAndMultiStrokeGestures() {
        // A (3 strokes)
        assertRecognizedInTop(
            "a",
            listOf(
                line(0.50f, 0.15f, 0.20f, 0.85f),
                line(0.50f, 0.15f, 0.80f, 0.85f),
                line(0.30f, 0.58f, 0.70f, 0.58f)
            )
        )
        // C
        assertRecognizedInTop("c", listOf(arc(0.55f, 0.5f, 0.30f, 0.35f, -45f, -315f)))
        // l (single thin vertical stroke -> online prior boosts l / 1)
        assertRecognizedInTop("l", listOf(line(0.50f, 0.15f, 0.50f, 0.85f)), maxRank = 2)
        // i (2 strokes: dot + stem)
        assertRecognizedInTop(
            "i",
            listOf(
                line(0.50f, 0.35f, 0.50f, 0.85f),
                listOf(StrokePoint(120f + 0.50f * 260f, 200f + 0.18f * 260f))
            ),
            maxRank = 2
        )
        // j (2 strokes: dot + hooked stem)
        assertRecognizedInTop(
            "j",
            listOf(
                line(0.58f, 0.32f, 0.58f, 0.72f) + arc(0.42f, 0.72f, 0.16f, 0.16f, 0f, 150f),
                listOf(StrokePoint(120f + 0.58f * 260f, 200f + 0.16f * 260f))
            ),
            maxRank = 2
        )
        // t (2 strokes)
        assertRecognizedInTop(
            "t",
            listOf(
                line(0.50f, 0.15f, 0.50f, 0.85f),
                line(0.22f, 0.35f, 0.78f, 0.35f)
            )
        )
        // x (2 strokes)
        assertRecognizedInTop(
            "x",
            listOf(
                line(0.20f, 0.20f, 0.80f, 0.80f),
                line(0.80f, 0.20f, 0.20f, 0.80f)
            )
        )
        // z
        assertRecognizedInTop(
            "z",
            listOf(
                line(0.20f, 0.20f, 0.80f, 0.20f) +
                    line(0.80f, 0.20f, 0.20f, 0.80f) +
                    line(0.20f, 0.80f, 0.80f, 0.80f)
            )
        )
    }
}
