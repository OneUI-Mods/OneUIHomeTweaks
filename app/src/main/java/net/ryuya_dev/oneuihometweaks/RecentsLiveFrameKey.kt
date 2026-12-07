package net.ryuya_dev.oneuihometweaks

/**
 * ライブタイル描画フレームの幾何パラメータが前回送信値と同一かを
 * 文字列生成やオブジェクト確保なしで判定する再利用キャッシュ。
 */
internal class RecentsLiveFrameKey {
    private var valid = false
    private val lastOutput = FloatArray(9)
    private var lastLeft = 0f
    private var lastTop = 0f
    private var lastRight = 0f
    private var lastBottom = 0f
    private val lastCorners = FloatArray(8)

    fun reset() {
        valid = false
    }

    /**
     * 前回記録した行列・矩形・角丸配列とビット単位で完全一致するか判定する。
     */
    fun matches(
        outputValues: FloatArray,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        corners: FloatArray,
    ): Boolean {
        if (!valid || outputValues.size < 9 || corners.size < 8) return false
        if (
            lastLeft.toRawBits() != left.toRawBits() ||
                lastTop.toRawBits() != top.toRawBits() ||
                lastRight.toRawBits() != right.toRawBits() ||
                lastBottom.toRawBits() != bottom.toRawBits()
        ) {
            return false
        }
        for (i in 0 until 9) {
            if (lastOutput[i].toRawBits() != outputValues[i].toRawBits()) return false
        }
        for (i in 0 until 8) {
            if (lastCorners[i].toRawBits() != corners[i].toRawBits()) return false
        }
        return true
    }

    /**
     * 今回送信した幾何パラメータを次回比較用に保存する。
     */
    fun update(
        outputValues: FloatArray,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        corners: FloatArray,
    ) {
        System.arraycopy(outputValues, 0, lastOutput, 0, 9)
        lastLeft = left
        lastTop = top
        lastRight = right
        lastBottom = bottom
        System.arraycopy(corners, 0, lastCorners, 0, 8)
        valid = true
    }
}
