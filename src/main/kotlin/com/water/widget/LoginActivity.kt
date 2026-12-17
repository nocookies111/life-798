package com.water.widget

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.text.TextUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.water.widget.ui.LoginPlatform
import com.water.widget.ui.LoginScreen
import com.water.widget.ui.LoginUiStateFactory
import com.water.widget.ui.WaterTheme
import org.json.JSONObject

/**
 * Compose 版登录页。两个入口都走 App 通道；支付宝小程序授权无法由第三方完成。
 */
class LoginActivity : ComponentActivity() {
    private var platform = LoginPlatform.APP
    private var phone = ""
    private var graphCode = ""
    private var smsCode = ""
    private var captchaKey = ""
    private var captchaBitmap: Bitmap? = null
    private var smsSent = false
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UI.applySystemBarAppearance(this, ThemeSettings.isDark(this))
        phone = intent.getStringExtra(EXTRA_PHONE).orEmpty()
        platform = if (intent.getBooleanExtra(EXTRA_APP, true)) LoginPlatform.APP else LoginPlatform.ALIPAY
        render()
    }

    companion object {
        private const val EXTRA_PHONE = "login_phone"
        private const val EXTRA_APP = "login_app"

        fun reloginIntent(context: android.content.Context, phone: String, app: Boolean) =
            android.content.Intent(context, LoginActivity::class.java)
                .putExtra(EXTRA_PHONE, phone)
                .putExtra(EXTRA_APP, app)
    }

    private fun render() {
        setContent {
            WaterTheme(mode = ThemeSettings.mode(this)) {
                LoginScreen(
                    state = LoginUiStateFactory.from(platform, captchaBitmap != null, smsSent, phone, graphCode, smsCode),
                    phone = phone,
                    graphCode = graphCode,
                    smsCode = smsCode,
                    captchaBitmap = captchaBitmap,
                    loading = loading,
                    onPlatformChange = { platform = it; smsSent = false; render() },
                    onPhoneChange = { phone = it.trim(); smsSent = false; render() },
                    onGraphCodeChange = { graphCode = it.trim(); render() },
                    onSmsCodeChange = { smsCode = it.trim(); render() },
                    onLoadCaptcha = { loadCaptcha() },
                    onSendSms = { sendSms() },
                    onLogin = { doLogin() },
                    onBack = { finish() }
                )
            }
        }
    }

    private fun loadCaptcha() {
        if (!isValidPhone(phone)) {
            toast("请输入正确的手机号")
            return
        }
        setLoading(true)
        captchaKey = IlifeApi.newCaptchaKey()
        IlifeApi.captcha(captchaKey) { bytes, err ->
            runOnUiThread {
                setLoading(false)
                if (bytes == null) {
                    toast("获取图形码失败: ${err ?: "未知错误"}")
                    return@runOnUiThread
                }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp == null) {
                    toast("图形码解析失败")
                    return@runOnUiThread
                }
                captchaBitmap = bmp
                smsSent = false
                toast("图形码已加载，请填写后发送短信")
                render()
            }
        }
    }

    private fun sendSms() {
        if (!isValidPhone(phone)) {
            toast("请输入正确的手机号")
            return
        }
        if (graphCode.isBlank()) {
            toast("请输入图形验证码")
            return
        }
        setLoading(true)
        IlifeApi.sendSms(phone, graphCode, captchaKey, true) { json, err ->
            runOnUiThread {
                setLoading(false)
                if (json == null) {
                    toast("发送出错: ${err ?: "未知错误"}")
                    return@runOnUiThread
                }
                val code = json.optInt("code", -999)
                if (code == 0) {
                    smsSent = true
                    toast("短信已发送，请查收")
                } else {
                    smsSent = false
                    toast("发送失败: ${json.optString("msg", "code=$code")}")
                }
                render()
            }
        }
    }

    private fun doLogin() {
        if (smsCode.isBlank()) {
            toast("请输入短信验证码")
            return
        }
        setLoading(true)
        val requestPhone = phone
        val requestPlatform = platform
        IlifeApi.login(requestPhone, smsCode, true) { json, err ->
            runOnUiThread {
                setLoading(false)
                if (json == null) {
                    toast("登录出错: ${err ?: "未知错误"}")
                    return@runOnUiThread
                }
                handleLoginResult(json, requestPhone, requestPlatform)
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun handleLoginResult(json: JSONObject, requestPhone: String, requestPlatform: LoginPlatform) {
        val code = json.optInt("code", -999)
        if (code != 0) {
            toast("登录失败: ${json.optString("msg", "code=$code")}")
            return
        }
        val al = json.optJSONObject("data")?.optJSONObject("al")
        val newToken = al?.optString("token") ?: ""
        if (newToken.isBlank()) {
            toast("登录返回异常：无 token")
            return
        }
        val loginData = al ?: return

        val existing = AccountStore.get(this, requestPhone)
        val account = existing ?: Account(requestPhone)
        account.appToken = newToken
        if (TextUtils.isEmpty(account.uid)) account.uid = loginData.optString("uid")
        if (TextUtils.isEmpty(account.eid)) account.eid = loginData.optString("eid")
        AccountStore.addOrUpdate(this, account)
        fetchUidAsync(requestPhone, newToken)
        toast(
            if (account.hasToken()) {
                "用水登录已完成。已保留手动导入的积分凭据；支付宝小程序授权不可用"
            } else {
                "用水登录已完成，可接水并使用 App 积分"
            }
        )
        setResult(Activity.RESULT_OK)
        finish()
    }

    private fun fetchUidAsync(targetPhone: String, token: String) {
        IlifeApi.viewInfoWithToken(token) { json, _ ->
            if (json != null && json.optInt("code", -999) == 0) {
                val data = json.optJSONObject("data")
                val id = data?.optString("id") ?: ""
                if (id.isNotBlank()) {
                    runOnUiThread { AccountStore.updateUid(this, targetPhone, token, id) }
                }
            }
        }
    }

    private fun setLoading(value: Boolean) {
        loading = value
        render()
    }

    private fun isValidPhone(value: String): Boolean = value.matches(Regex("^1\\d{10}$"))

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
