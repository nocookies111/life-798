package com.water.widget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.water.widget.AccountStore
import com.water.widget.IlifeApi
import com.water.widget.UseScorePreference
import com.water.widget.UseScoreSync

/**
 * 「使用积分」账号偏好开关。
 *
 * 默认开启；切换时会写入服务端（POST /acc/upt {useScore:0|1}）并读回确认，
 * 读回不符则回滚为服务端实际值，不谎报成功。写入失败保留用户期望值但标为未确认。
 */
@Composable
internal fun UseScoreSettingsRow() {
    val context = LocalContext.current
    val revision by UseScorePreference.revision.collectAsState()
    val accountKey = remember(revision) {
        val account = AccountStore.getCurrent(context)
        account?.phone?.takeIf { it.isNotBlank() } ?: account?.uid ?: ""
    }
    val stored = remember(context, accountKey, revision) {
        UseScorePreference.read(context, accountKey)
    }

    var pending by remember { mutableStateOf<Boolean?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }

    val subtitle = when {
        accountKey.isBlank() -> "请先完成用水登录"
        feedback != null -> feedback!!
        stored.confirmed -> if (stored.enabled) "已开启 · 结算时优先抵扣积分" else "已关闭 · 不使用积分抵扣"
        else -> if (stored.enabled) "默认开启 · 尚未确认服务端状态" else "已关闭 · 尚未确认服务端状态"
    }

    Surface(
        onClick = { if (accountKey.isNotBlank()) pending = !stored.enabled },
        enabled = accountKey.isNotBlank(),
        shape = WaterShapeTokens.card,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.ToggleOn, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                Text("使用积分", fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            Switch(checked = stored.enabled, onCheckedChange = null, enabled = false)
        }
    }

    pending?.let { desired ->
        val account = AccountStore.getCurrent(context)
        val token = account?.appToken
        if (token.isNullOrBlank()) {
            feedback = "需要用水登录信息"
            pending = null
        } else {
            IlifeApi.setUseScore(token, desired) { writeJson, _ ->
                if (!UseScoreSync.evaluateWrite(writeJson)) {
                    UseScorePreference.markEnabled(context, accountKey, desired, false)
                    feedback = "写入失败，下次出水前会重试"
                    pending = null
                } else {
                    IlifeApi.readUseScore(token) { readJson, _ ->
                        val after = UseScoreSync.evaluateRead(readJson)
                        val ok = after != null && after == if (desired) 1 else 0
                        val finalState = if (ok) desired else (after == 1)
                        UseScorePreference.markEnabled(context, accountKey, finalState, ok)
                        feedback = if (ok) {
                            if (desired) "已开启，结算时优先抵扣积分" else "已关闭积分抵扣"
                        } else {
                            "服务端未生效，已按服务端状态恢复"
                        }
                        pending = null
                    }
                }
            }
        }
    }

    feedback?.let { text ->
        AlertDialog(
            onDismissRequest = { feedback = null },
            title = { Text("使用积分") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { feedback = null }) { Text("知道了") } }
        )
    }
}

