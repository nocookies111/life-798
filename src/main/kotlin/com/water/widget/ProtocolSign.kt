package com.water.widget

import java.net.URLEncoder

/** 官方 3.1.10 已核对过的请求签名。积分任务的旧 MD5 盐值签名仍留在 Signer。 */
object ProtocolSign {
    const val LOGIN = "/api/v1/acc/login"
    const val START = "/api/v1/dev/start"
    const val END = "/api/v1/dev/end"
    const val SCORE = "/api/v1/acc/score/score-send"

    @JvmStatic
    fun login(phone: String, smsCode: String, timeMs: Long): String {
        val bucketSeconds = (timeMs / 30_000L) * 30L
        return OctSignature.sign("authCode=$smsCode&un=$phone", phone, LOGIN, bucketSeconds)
    }

    /** 身份或服务端时间不够时返回 null，调用方不得发送未签名的启停请求。 */
    @JvmStatic
    fun device(
        query: Map<String, String>,
        token: String,
        uid: String,
        endpoint: String,
        serverTimeMs: Long
    ): String? {
        if (serverTimeMs <= 0 || token.length < 8 || token.any { it !in '!'..'~' } ||
            uid.length < 8 || uid.isBlank()
        ) return null
        val bucketSeconds = (serverTimeMs / 30_000L) * 30L
        val normalized = query.toSortedMap().entries.mapNotNull { (key, value) ->
            if (key != "args") "$key=$value"
            else value.takeUnless { it.isBlank() }?.let { "args=${URLEncoder.encode(it, "UTF-8")}" }
        }.joinToString("&")
        val payload = normalized + bucketSeconds + token.takeLast(8) + uid.takeLast(8)
        return OctSignature.sign(payload, token, endpoint, bucketSeconds)
    }

    /** App 通道积分上报。adId 按参数名排序后签名，不再使用 3.1.9 的 MD5 盐值。 */
    @JvmStatic
    fun score(adId: String, token: String, uid: String, serverTimeMs: Long): String {
        require(adId.isNotBlank() && adId.none(Char::isISOControl)) { "缺少任务标识" }
        require(token.length >= 8 && uid.length >= 8) { "缺少账号标识" }
        require(serverTimeMs > 0) { "缺少服务端时间" }
        val bucketSeconds = (serverTimeMs / 30_000L) * 30L
        val normalized = adId.split('&').sortedBy { it.substringBefore('=') }.joinToString("&")
        val payload = normalized + bucketSeconds + token.takeLast(8) + uid.takeLast(8)
        return OctSignature.sign(payload, token, SCORE, bucketSeconds)
    }
}
