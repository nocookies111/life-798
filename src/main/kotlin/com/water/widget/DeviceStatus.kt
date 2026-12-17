package com.water.widget

import org.json.JSONObject

/**
 * 设备业务状态（DeviceInfo.gene.status）。
 *
 * 依据参考客户端逆向报告 §7.2：0 关闭 / 1 开机 / 2 异常 / 10 运行中 /
 * 20 冲水中 / 30 准备中 / 99 锁定（待机，展示为在线）/ 98 强制禁用。
 *
 * 对水机而言，只有 99 才是可再次启动的待机态；1/30/10/20 都属于"已启动"，
 * 因为服务端接受 dev/start 后设备会先离开 99，再进入准备/运行。把 1/30 当作
 * 空闲会导致重复启动并被服务端以「设备准备中」拒绝。
 */
object DeviceStatus {
    const val OFF: Int = 0
    const val ON: Int = 1
    const val ERROR: Int = 2
    const val WORK: Int = 10
    const val FLUSH: Int = 20
    const val PREPARE: Int = 30
    const val LOCKED: Int = 99
    const val FORCE_LOCKED: Int = 98

    /** 缺水机"正在使用/准备中"的判定，仅用于决定是否继续轮询。 */
    fun isInUse(status: Int?): Boolean =
        status == ON || status == PREPARE || status == WORK || status == FLUSH

    /** 设备侧是否已回到可再次启动的待机态。 */
    fun isStandby(status: Int?): Boolean = status == LOCKED

    /** 异常态：不该继续等待自动结束，也不该据此判断已停止。 */
    fun isAbnormal(status: Int?): Boolean = status == ERROR || status == FORCE_LOCKED
}

data class DeviceStatusSnapshot(
    val id: String,
    val status: Int?,
    val networkStatus: Int?
)

/**
 * 解析 GET /ui/app/dev/status 的局部响应。
 * device 只有 id/status/gene/subs/ext，没有 bm/ep；缺字段时返回 null，调用方保持上一状态。
 */
object DeviceStatusParser {
    fun parse(json: JSONObject?, expectedDid: String): DeviceStatusSnapshot? {
        if (json == null || json.optInt("code", -999) != 0) return null
        val data = json.optJSONObject("data") ?: return null
        val device = data.optJSONObject("device") ?: return null
        val id = device.optString("id", "")
        // 响应可能来自上一台设备（切换设备时的在途请求），不能据此改动当前会话。
        if (id.isEmpty() || id != expectedDid) return null
        val status = if (device.has("gene")) {
            device.optJSONObject("gene")?.optInt("status", Int.MIN_VALUE)
        } else {
            null
        }
        val normalizedStatus = when (status) {
            null, Int.MIN_VALUE -> null
            else -> status
        }
        val networkStatus = if (device.has("status")) device.optInt("status", Int.MIN_VALUE) else null
        return DeviceStatusSnapshot(
            id = id,
            status = normalizedStatus,
            networkStatus = when (networkStatus) {
                null, Int.MIN_VALUE -> null
                else -> networkStatus
            }
        )
    }
}
