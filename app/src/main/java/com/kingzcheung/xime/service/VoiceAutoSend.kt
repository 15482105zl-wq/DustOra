package com.kingzcheung.xime.service

/**
 * 说完即发（本地版，2026-12-13 对照豆包补）：开关开着时，识别结果上屏后等一小会儿
 * （等待时长可调），没人接着说话/打字就按「按住说话右边」同一规则发送：
 * 输入框能发送（发送、前往、搜索）才执行那个动作，不能发送就什么都不做，不补换行。
 *
 * 旧实现核查：2026-12-10 精简改版加过一版，2026-12-11 删掉。它只是一个旗标，
 * onVoiceComplete 时立即 performEditorAction，不依赖任何在线接口；但没有等待和倒计时，
 * 说完立刻发、没法取消。这次重写：复用现有「最终结果上屏后才发送」路径，
 * 加上等待时长、倒计时条和取消条件。
 *
 * 这里只放可测的判定；倒计时本身在宿主（XimeInputMethodService）用主线程 Handler 走。
 */
internal object VoiceAutoSend {

    /** 倒计时期间振幅达到这个值算又开口说话了，取消倒计时（和静音判定的说话阈值同档）。 */
    const val SPEAKING_AMPLITUDE = 0.03f

    const val MIN_WAIT_MS = 1_000L
    const val MAX_WAIT_MS = 5_000L
    const val DEFAULT_WAIT_MS = 2_000L

    fun clampWaitMs(waitMs: Long): Long = waitMs.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS)

    /**
     * 一段识别文字上屏后，要不要开始倒计时。
     * [action] 是 EnterKeyAction.voiceHoldAction 的结果：null 表示这个框不能发送，
     * 那就什么都不做（不补换行）；[slideSendPending] 是按住说话已经滑右松手、
     * 发送已经在路上了，不再叠一层倒计时，免得发两次。
     */
    fun shouldStartCountdown(
        enabled: Boolean,
        hasText: Boolean,
        internalTarget: Boolean,
        action: Int?,
        slideSendPending: Boolean,
    ): Boolean = enabled && hasText && !internalTarget && action != null && !slideSendPending

    /**
     * 倒计时走完时还能不能发：开关还开着、没换输入框（会话没变）、框还是能发送的那个动作、
     * 光标前文字和上屏那一刻一模一样（用户没打字、没删字、没挪光标改别处）。
     */
    /**
     * 倒计时期间又开口说话就取消：SenseVoice 说话中没有临时结果，光靠临时结果取消
     * （onVoicePartialActivity）接不住——定稿上屏开始倒计时后用户接着说下一句，
     * 倒计时照走就会把没说完的话发出去。振幅帧是说话中最早的信号，达到说话阈值就取消；
     * 取消后下一句定稿上屏会重新开始倒计时（shouldStartCountdown 不受影响）。
     */
    fun shouldCancelCountdownOnAmplitude(amplitude: Float, countingDown: Boolean): Boolean =
        amplitude >= SPEAKING_AMPLITUDE && countingDown

    fun shouldFire(
        enabled: Boolean,
        internalTarget: Boolean,
        action: Int?,
        sessionUnchanged: Boolean,
        textUnchanged: Boolean,
    ): Boolean = enabled && !internalTarget && action != null && sessionUnchanged && textUnchanged
}
