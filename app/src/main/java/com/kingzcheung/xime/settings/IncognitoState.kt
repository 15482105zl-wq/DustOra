package com.kingzcheung.xime.settings

import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.util.Locale

/**
 * 当前是否无痕：用户手动开启，或当前输入框为密码 / 宿主声明 IME_FLAG_NO_PERSONALIZED_LEARNING。
 * 无痕时不学新词、不调词频、不记联想与剪贴板历史、不派发打字统计；已有数据照常使用。
 * 主线程写、引擎线程与剪贴板监听读，volatile 保证可见性。
 */
object IncognitoState {
    @Volatile var manual: Boolean = false
    @Volatile var sensitiveEditor: Boolean = false
    /**
     * 剪贴板只看这个：当前开着的是藏字的密码框，离开输入框就清掉。以前剪贴板看 [sensitiveEditor]，
     * 浏览器无痕页（NO_PERSONALIZED_LEARNING）、借「可见密码」关联想的地址栏和搜索框、离开密码框后
     * 没清的旧状态，都把网页上复制的普通文字当成密码藏起来（用户 11-09）。
     */
    @Volatile var passwordField: Boolean = false
    /**
     * Clipboard search is open: what is typed into it is never learned or sent to plugins. Kept
     * apart from [sensitiveEditor], which every new input field rewrites.
     */
    @Volatile var clipboardSearch: Boolean = false
    val active: Boolean get() = manual || sensitiveEditor || clipboardSearch

    fun isSensitiveEditor(attribute: EditorInfo?): Boolean {
        if (attribute == null) return false
        val cls = attribute.inputType and InputType.TYPE_MASK_CLASS
        val variation = attribute.inputType and InputType.TYPE_MASK_VARIATION
        val isPassword = when (cls) {
            InputType.TYPE_CLASS_TEXT -> variation in intArrayOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            )
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        val noPersonalized = attribute.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
        return isPassword || noPersonalized
    }

    /**
     * 验证码框尽力识别：Android 没有验证码专用的 inputType，普通数字/文字验证码框和金额、数量框
     * 长得一模一样，只能看宿主给的提示文字（hintText / label）和控件名（fieldName）里有没有
     * 「验证码 / OTP」一类词。边界：提示和控件名都没写明的验证码框（包括一格一位的分格验证码）
     * 认不出来；反过来提示里带这些词的普通框会被误认。误认的代价只是这次不提前加载语音模型，
     * 所以宁可多认。只用于提前加载这类「宁可不做」的场合，不进 [active]：不因此关学习和联想。
     */
    fun isVerificationCodeEditor(attribute: EditorInfo?): Boolean {
        if (attribute == null) return false
        val text = listOfNotNull(attribute.hintText, attribute.label, attribute.fieldName)
            .joinToString(" ") { it.toString() }
            .lowercase(Locale.ROOT).replace('_', ' ').replace('-', ' ')
        return VERIFICATION_CODE_HINT.containsMatchIn(text)
    }

    private val VERIFICATION_CODE_HINT = Regex(
        "验证码|驗證碼|校验码|校驗碼|核验码|核驗碼|确认码|確認碼|动态码|動態碼|" +
            "认证码|認證碼|安全码|安全碼|短信码|一次性密码|一次性密碼|" +
            "\\b(?:otp|2fa|captcha|passcode|auth code|sms code|login code|verify code|" +
            "verification code|confirmation code|security code|authentication code|" +
            "one time (?:code|password|pin))\\b"
    )

    /** 藏字的密码框：文字密码、网页密码、数字密码。「可见密码」常被用来关联想，不算。 */
    fun isPasswordField(attribute: EditorInfo?): Boolean {
        if (attribute == null) return false
        val variation = attribute.inputType and InputType.TYPE_MASK_VARIATION
        return when (attribute.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
