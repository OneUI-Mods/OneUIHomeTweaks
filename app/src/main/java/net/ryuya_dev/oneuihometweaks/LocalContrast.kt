package net.ryuya_dev.oneuihometweaks

import java.util.Arrays
import kotlin.jvm.JvmStatic
import kotlin.math.abs
import kotlin.math.pow

/* Contrast of real sRGB pixels; unknown/transparent regions never invent a color. */
object LocalContrast {
    const val BLACK: Int = -0x1000000
    const val WHITE: Int = -0x1

    @JvmStatic /* The same local pixels must settle before replacing a label's last displayed color. */
    fun settled(before: IntArray?, after: IntArray?): Boolean {
        if (before == null || after == null || before.size != after.size || after.size < 8)
            return false
        var difference: Long = 0
        for (i in before.indices) {
            difference += abs((before[i] and 255) - (after[i] and 255))
            difference += abs(((before[i] shr 8) and 255) - ((after[i] shr 8) and 255))
            difference += abs(((before[i] shr 16) and 255) - ((after[i] shr 16) and 255))
        }
        return difference <= after.size * 3L * 4 // Average change at most four sRGB levels/channel.
    }

    private val linear = DoubleArray(256) { component ->
        val value = component / 255.0
        if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }

    /**
     * 局所コントラストの判定結果。
     * [confident] が true のときは白黒どちらの視認性優位も明確であり、1 フレーム目から即時適用できる。
     */
    internal data class Decision(val color: Int, val confident: Boolean)

    private const val HYSTERESIS_RATIO = 1.12
    private const val CONFIDENT_RATIO = 1.45

    @JvmStatic
    fun choose(pixels: IntArray, previous: Int?): Int? =
        choose(pixels, previous, DoubleArray(pixels.size))

    internal fun choose(pixels: IntArray, previous: Int?, luminance: DoubleArray): Int? =
        evaluate(pixels, previous, luminance)?.color

    /**
     * 実ピクセルの相対輝度から最適な文字色と確信度を算出する。
     * 不透明ピクセルが不足する場合は null を返し、推測による誤着色を防ぐ。
     */
    internal fun evaluate(pixels: IntArray, previous: Int?, luminance: DoubleArray): Decision? {
        var count = 0
        for (pixel in pixels) {
            if ((pixel ushr 24) < 240) continue
            luminance[count++] =
                0.2126 * linear[(pixel shr 16) and 255] +
                    0.7152 * linear[(pixel shr 8) and 255] +
                    0.0722 * linear[pixel and 255]
        }
        if (count < 8 || count < pixels.size * 0.75) return null
        Arrays.sort(luminance, 0, count)
        // 白文字のコントラストは輝度が高いほど下がるため、黒文字とは逆側のパーセンタイルを参照する。
        val lowerFifth = (count - 1) / 5
        val b = (luminance[lowerFifth] + 0.05) / 0.05
        val w = 1.05 / (luminance[count - 1 - lowerFifth] + 0.05)
        val chosen =
            when {
                previous == BLACK && w <= b * HYSTERESIS_RATIO -> BLACK
                previous == WHITE && b <= w * HYSTERESIS_RATIO -> WHITE
                b >= w -> BLACK
                else -> WHITE
            }
        val confident =
            if (chosen == BLACK) b >= w * CONFIDENT_RATIO else w >= b * CONFIDENT_RATIO
        return Decision(chosen, confident)
    }

}
