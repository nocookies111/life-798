package com.water.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProtocolSignTest {
    @Test
    fun loginMatchesTheVerified310VectorsAcrossTheBucketBoundary() {
        assertEquals(
            "ffd2ec0bdb0b09d19c65989bf9ab6608",
            ProtocolSign.login("10000000000", "123456", 1_794_395_790_000)
        )
        assertEquals(
            "a9a58907570ff8101e74c9ba38a511f1",
            ProtocolSign.login("10012345678", "001234", 1_794_395_819_999)
        )
        assertEquals(
            "daa007d403aee4542961d9c93b03be3a",
            ProtocolSign.login("10012345678", "001234", 1_794_395_820_000)
        )
    }

    @Test
    fun deviceStartSortsKeysAndSkipsBlankArguments() {
        val query = linkedMapOf(
            "did" to "fixture-1",
            "upgrade" to "true",
            "ptype" to "91",
            "args" to "模式 A+B & = >",
            "rcp" to "false",
            "cnt" to "1"
        )
        assertEquals(
            "07f5cc946073de9db69f558388cd93a6",
            ProtocolSign.device(query, "abcdefghijklmnop", "owner-0123456789", ProtocolSign.START, 1_792_944_010_000L)
        )
    }

    @Test
    fun deviceEndChangesAtTheNextServerTimeWindow() {
        val query = mapOf("did" to "fixture-1", "rcp" to "false")
        assertEquals(
            "5652e6e06130bded2b187ea47f16bae7",
            ProtocolSign.device(query, "abcdefghijklmnop", "owner-0123456789", ProtocolSign.END, 1_792_944_029_999L)
        )
        assertEquals(
            "8a75b673e4b108b12390d71256cf911a",
            ProtocolSign.device(query, "abcdefghijklmnop", "owner-0123456789", ProtocolSign.END, 1_792_944_030_000L)
        )
    }

    @Test
    fun deviceSignRefusesMissingIdentityOrServerTime() {
        val query = mapOf("did" to "fixture-1", "rcp" to "false")
        assertNull(ProtocolSign.device(query, "abcdefghijklmnop", "owner-0123456789", ProtocolSign.END, 0))
        assertNull(ProtocolSign.device(query, "short", "owner-0123456789", ProtocolSign.END, 1_792_944_010_000L))
        assertNull(ProtocolSign.device(query, "abcdefghijklmnop", "short", ProtocolSign.END, 1_792_944_010_000L))
    }

    @Test
    fun appScoreSignChangesWhenTheServerTimeWindowChanges() {
        val earlier = ProtocolSign.score("DAILY_CHECK_IN", "prefix-tokenEND", "prefix-user-END", 629_999L)
        val later = ProtocolSign.score("DAILY_CHECK_IN", "prefix-tokenEND", "prefix-user-END", 630_000L)
        assertEquals(32, earlier.length)
        assertNotEquals(earlier, later)
    }
}
