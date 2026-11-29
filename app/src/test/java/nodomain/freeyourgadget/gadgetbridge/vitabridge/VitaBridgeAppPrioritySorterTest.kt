/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeAppPrioritySorterTest {

    @Test
    fun socialAndPaymentApps_rankBeforeDailyLifeAndOtherApps() {
        val wechat = VitaBridgeAppPrioritySorter.priorityRank("com.tencent.mm", "微信")
        val qq = VitaBridgeAppPrioritySorter.priorityRank("com.tencent.mobileqq", "QQ")
        val alipay = VitaBridgeAppPrioritySorter.priorityRank("com.eg.android.AlipayGphone", "支付宝")
        val bank = VitaBridgeAppPrioritySorter.priorityRank("com.example.mybank", "某某银行")
        val meituan = VitaBridgeAppPrioritySorter.priorityRank("com.sankuai.meituan", "美团")
        val randomApp = VitaBridgeAppPrioritySorter.priorityRank("com.random.game", "消消乐")

        assertTrue(wechat < qq)
        assertTrue(qq < alipay)
        assertTrue(alipay < bank)
        assertTrue(bank < meituan)
        assertTrue(meituan < randomApp)
    }
}
