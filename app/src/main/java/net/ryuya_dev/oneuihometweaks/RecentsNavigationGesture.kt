package net.ryuya_dev.oneuihometweaks

import kotlin.jvm.JvmField
import kotlin.jvm.JvmRecord
import kotlin.math.abs
import kotlin.math.max

/**
 * ライブタイル保持中のネイティブ Recents ウィンドウ内でホーム・戻るジェスチャーを判定する。
 *
 * 左右エッジ領域内の静止タップは子ビュー（右端のライブカード等）へそのまま通し、
 * 内側スワイプがしきい値を超えた時点でのみ子ビューへ `ACTION_CANCEL` を送って操作を引き取る。
 */
class RecentsNavigationGesture(
    width: Int,
    height: Int,
    left: Int,
    right: Int,
    bottom: Int,
    slop: Int,
) {
    @JvmRecord
    data class Decision(
        val consume: Boolean,
        val command: Int,
        val cancelChild: Boolean = false,
    ) {
        override fun toString(): String =
            "Decision[consume=$consume, command=$command, cancelChild=$cancelChild]"
    }

    private val width: Int
    private val height: Int
    private val left: Int
    private val right: Int
    private val bottom: Int
    private val slop: Int
    private val backEngageSlop: Float
    private var down: Long = 0
    private var startX: Float = 0f
    private var startY: Float = 0f
    private var key: Int = 0
    private var direction: Int = 0
    private var blocked: Boolean = false

    init {
        require(
            !(width <= 0 ||
                height <= 0 ||
                left <= 0 ||
                right <= 0 ||
                bottom <= 0 ||
                left >= width * .2f ||
                right >= width * .2f ||
                bottom >= height * .1f ||
                slop <= 0)
        ) {
            "Unknown native navigation regions"
        }
        this.width = width
        this.height = height
        this.left = left
        this.right = right
        this.bottom = bottom
        this.slop = slop
        // RecyclerView の横スクロール開始 (slop) より手前で戻るジェスチャーを引き取り、
        // カードが 1px も動かないようにしつつ静止タップや微ブレは子ビューへ通す。
        this.backEngageSlop = max(1f, slop * BACK_ENGAGE_SLOP_RATIO)
    }

    fun event(
        downTime: Long,
        action: Int,
        pointers: Int,
        x: Float,
        y: Float,
    ): RecentsNavigationGesture.Decision? {
        if (action == 0) {
            down = 0
            key = 0
            blocked = false
            if (
                pointers == 1 &&
                    downTime > 0 &&
                    java.lang.Float.isFinite(x) &&
                    java.lang.Float.isFinite(y) &&
                    x >= 0 &&
                    x <= width &&
                    y >= 0 &&
                    y <= height
            ) {
                if (y >= height - bottom && x >= width * .04f && x <= width * .96f)
                    key = RecentsNavigationGesture.HOME
                else if (y < height - bottom && (x <= left || x >= width - right)) {
                    key = RecentsNavigationGesture.BACK
                    direction = if (x < width * .5f) 1 else -1
                }
                if (key != 0) {
                    down = downTime
                    startX = x
                    startY = y
                }
            }
        }
        val wasBlocked = blocked
        var cancelChild = false
        if (
            pointers != 1 ||
                action == 3 ||
                !java.lang.Float.isFinite(x) ||
                !java.lang.Float.isFinite(y) ||
                downTime != down
        ) {
            down = 0
            key = 0
        } else if (action == 2 && down != 0L && key == RecentsNavigationGesture.BACK && !blocked) {
            val inward: Float = (x - startX) * direction
            val vertical: Float = abs(y - startY)
            if (inward >= backEngageSlop && vertical < inward) {
                // 内側スワイプ確定: このイベントで子ビューへ ACTION_CANCEL を1回送り、以後は完全遮断する。
                blocked = true
                cancelChild = true
            } else if (vertical > slop && vertical >= inward) {
                // 縦方向スワイプ（カードの上スワイプ終了等）は戻る候補を解除して子ビューへ委譲する。
                down = 0
                key = 0
            }
        }
        var command: Int = 0
        if (action == 1 && down != 0L) {
            val up: Float = startY - y
            val inward: Float = (x - startX) * direction
            if (
                key == RecentsNavigationGesture.HOME &&
                    y < height * .9f &&
                    up > slop &&
                    abs(x - startX) < up
            )
                command = RecentsNavigationGesture.HOME
            else if (
                key == RecentsNavigationGesture.BACK && inward > slop && abs(y - startY) < inward
            )
                command = RecentsNavigationGesture.BACK
        }
        // 既に横取り済みなら今回のイベントもそのまま消費する。未横取りのままコマンド確定した場合は
        // 子ビューへ ACTION_CANCEL を流してクリック誤発火やフリングを防ぐ。
        val consume: Boolean = wasBlocked
        if (command != 0 && !consume) {
            cancelChild = true
        }
        if (action == 1 || action == 3) {
            down = 0
            key = 0
            blocked = false
        }
        return RecentsNavigationGesture.Decision(consume, command, cancelChild)
    }

    companion object {
        const val HOME: Int = 3
        const val BACK: Int = 4
        private const val BACK_ENGAGE_SLOP_RATIO: Float = 0.75f

        @JvmField
        val NONE: RecentsNavigationGesture.Decision = RecentsNavigationGesture.Decision(false, 0, false)
    }
}
