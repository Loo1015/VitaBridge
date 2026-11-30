package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeHcStatusFormatterTest {

    @Test
    fun formatsActiveSyncProgressInChineseAndStripsIsoRange() {
        val formatted = VitaBridgeHcStatusFormatter.format(
            rawStatus = null,
            activeProgress = "Syncing HONOR Band 10 SLEEP 2026-11-30T00:00:00Z to 2026-11-30T08:00:00Z"
        )
        assertEquals("正在同步：HONOR Band 10 · 睡眠", formatted)
        assertFalse(formatted.contains("2026-11-30T"))
    }

    @Test
    fun filtersZeroCountsAndTranslatesRecordTypes() {
        val raw = "08:15 完成了同步 (StepsRecord: 120, HeartRateRecord: 0, SleepSessionRecord: 2)"
        val formatted = VitaBridgeHcStatusFormatter.format(raw)
        assertEquals("08:15 已同步 · 步数 120、睡眠 2", formatted)
    }

    @Test
    fun returnsFriendlyErrorMessageWithoutStackDetails() {
        val formatted = VitaBridgeHcStatusFormatter.format("09:30 Sync failed: SecurityException")
        assertEquals("09:30 同步遇到问题，请检查权限后重试", formatted)
    }

    @Test
    fun returnsReadyMessageForBlankInput() {
        assertEquals("已就绪", VitaBridgeHcStatusFormatter.format("   "))
    }
}
