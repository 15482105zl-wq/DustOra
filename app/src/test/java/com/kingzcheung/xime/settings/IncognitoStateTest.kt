package com.kingzcheung.xime.settings

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语音提前加载的敏感框判定（调用处传 sensitiveEditor，见 AsrSupport.preloadOnKeyboardShown）：
 * 密码/可见密码走 isSensitiveEditor，普通数字验证码框靠提示文字尽力认。
 */
class IncognitoStateTest {

    private fun field(inputType: Int, hint: String? = null, label: String? = null,
        fieldName: String? = null) = EditorInfo().apply {
        this.inputType = inputType
        hintText = hint
        this.label = label
        this.fieldName = fieldName
    }

    private fun preloadSensitive(info: EditorInfo?) =
        IncognitoState.isSensitiveEditor(info) || IncognitoState.isVerificationCodeEditor(info)

    @Test fun passwordAndVisiblePasswordFieldsAreSensitive() {
        assertTrue(preloadSensitive(field(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)))
        assertTrue(preloadSensitive(field(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)))
        assertTrue(preloadSensitive(field(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)))
        assertTrue(preloadSensitive(field(
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)))
    }

    @Test fun plainNumberVerificationCodeFieldIsRecognisedByHintLabelOrFieldName() {
        // 普通数字验证码框：inputType 和金额框一样，只能靠提示/标签/控件名。
        assertTrue(preloadSensitive(field(InputType.TYPE_CLASS_NUMBER, hint = "请输入短信验证码")))
        assertTrue(preloadSensitive(field(InputType.TYPE_CLASS_NUMBER, label = "验证码")))
        assertTrue(preloadSensitive(field(InputType.TYPE_CLASS_TEXT, hint = "Enter verification code")))
        assertTrue(preloadSensitive(field(InputType.TYPE_CLASS_NUMBER, fieldName = "et_otp_code")))
        assertTrue(preloadSensitive(field(InputType.TYPE_CLASS_NUMBER, fieldName = "sms_verify_code")))
    }

    @Test fun ordinaryFieldsAreNotSensitive() {
        assertFalse(preloadSensitive(field(InputType.TYPE_CLASS_TEXT, hint = "说点什么")))
        assertFalse(preloadSensitive(field(InputType.TYPE_CLASS_NUMBER, hint = "请输入金额")))
        assertFalse(preloadSensitive(field(InputType.TYPE_CLASS_NUMBER, hint = "数量")))
        assertFalse(preloadSensitive(field(InputType.TYPE_CLASS_PHONE, hint = "手机号")))
        // 边界：提示和控件名都没写明的数字框认不出是不是验证码，按普通框处理。
        assertFalse(preloadSensitive(field(InputType.TYPE_CLASS_NUMBER)))
        assertFalse(preloadSensitive(null))
    }
}
