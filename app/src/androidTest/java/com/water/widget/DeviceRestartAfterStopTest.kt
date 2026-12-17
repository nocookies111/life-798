package com.water.widget

import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

/**
 * issue #26：app 内关水后必须能再次启动。
 *
 * 旧实现里 dev/end 成功后 ACTION_QUERY_AFTER_STOP 只清了 WaterControlState，
 * 却让收尾账单查询继续持有 ACTIVE_RESERVATION_ID（最长 10 分钟），
 * 导致 WaterService.start() 的 CAS 失败并返回 ALREADY_RUNNING。
 */
class DeviceRestartAfterStopTest {
    @Test fun settlementReleasesAllActiveLocks() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as Application
        fun atomic(name: String): AtomicLong = WaterService::class.java
            .getDeclaredField(name).apply { isAccessible = true }.get(null) as AtomicLong
        val active = atomic("ACTIVE_RESERVATION_ID")
        val starting = atomic("STARTING_RESERVATION_ID")
        val settling = atomic("SETTLING_RESERVATION_ID")
        val release = WaterService::class.java
            .getDeclaredMethod("releaseReservation", java.lang.Long.TYPE).apply { isAccessible = true }

        instrumentation.runOnMainSync {
            active.set(700L)
            starting.set(700L)
            settling.set(0L)
            WaterControlState.begin(700L, "restart-account", "restart-device")
            try {
                release.invoke(null, 700L)
                assertEquals(0L, active.get())
                assertEquals(0L, starting.get())
                assertEquals(0L, settling.get())
                assertNull(WaterControlState.state.value)

                // 旧的收尾会话可单独持有 SETTLING 锁，但不得占用 ACTIVE 锁。
                settling.set(700L)
                assertTrue(active.compareAndSet(0L, 701L))
                assertEquals(700L, settling.get())
            } finally {
                active.set(0L)
                starting.set(0L)
                settling.set(0L)
                WaterControlState.clear(700L)
            }
        }
    }
}
