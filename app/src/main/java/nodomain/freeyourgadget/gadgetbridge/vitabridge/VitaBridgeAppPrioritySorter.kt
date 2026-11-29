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

/**
 * Smart everyday priority sorter for the Notification App Whitelist.
 * Places high-frequency messaging/social apps first, payment/banking apps second,
 * daily life/delivery/transit apps third, and remaining apps alphabetically after.
 */
object VitaBridgeAppPrioritySorter {

    private val SOCIAL_PRIORITY_PACKAGES: List<String> = listOf(
        "com.tencent.mm",              // WeChat
        "com.tencent.mobileqq",        // QQ
        "com.tencent.tim",             // TIM
        "com.tencent.wework",          // WeCom
        "com.alibaba.android.rimet",   // DingTalk
        "com.ss.android.lark",         // Feishu / Lark
        "com.larksuite.suite",
        "com.android.mms",             // SMS
        "com.google.android.apps.messaging",
        "com.hihonor.mms",
        "com.huawei.message",
        "com.miui.mms",
        "com.samsung.android.messaging",
        "com.android.dialer",          // Phone
        "com.google.android.dialer",
        "com.hihonor.contacts",
        "com.huawei.contacts",
        "org.telegram.messenger",      // Telegram
        "org.telegram.messenger.web",
        "com.whatsapp",                // WhatsApp
        "com.whatsapp.w4b",
        "com.xingin.xhs",              // Xiaohongshu
        "com.sina.weibo",              // Weibo
        "com.ss.android.ugc.aweme",    // Douyin
        "com.discord",                 // Discord
        "jp.naver.line.android",       // LINE
        "com.Slack",                   // Slack
        "org.thoughtcrime.securesms",  // Signal
        "com.zhihu.android",           // Zhihu
        "tv.danmaku.bili"              // Bilibili
    )

    private val PAYMENT_PRIORITY_PACKAGES: List<String> = listOf(
        "com.eg.android.AlipayGphone", // Alipay
        "com.unionpay",                // UnionPay
        "cmb.pb",                      // China Merchants Bank
        "com.cmbchina.ccd.pluto.cmbActivity", // Zhangshang Shenghuo
        "com.icbc",                    // ICBC
        "com.chinamworld.main",        // CCB
        "com.android.bankabc",         // ABC
        "com.chinamworld.bocmbci",     // BOC
        "com.bankcomm.Bankcomm",       // BoCom
        "com.pingan.paces.ccms",       // Ping An
        "com.yitong.mbank.psbc",       // PSBC
        "com.spdbccc.app",             // SPDB
        "com.ecitic.bank.mobile",      // CITIC
        "com.cib.cibmb",               // CIB
        "com.cebbank.mobile.cemb",     // CEB
        "cn.com.cmbc.newmbank",        // CMBC
        "com.google.android.apps.walletnfcrel",
        "com.paypal.android.p2pmobile"
    )

    private val DAILY_LIFE_PRIORITY_PACKAGES: List<String> = listOf(
        "com.sankuai.meituan",         // Meituan
        "com.sankuai.meituan.takeoutnew",
        "me.ele",                      // Ele.me
        "com.sdu.didi.psnger",         // Didi
        "com.autonavi.minimap",        // Amap
        "com.baidu.BaiduMap",          // Baidu Maps
        "com.taobao.taobao",           // Taobao
        "com.jingdong.app.mall",       // JD
        "com.xunmeng.pinduoduo",       // PDD
        "com.cainiao.wireless",        // Cainiao
        "com.sf.activity",             // SF Express
        "com.MobileTicket",            // 12306
        "com.umetrip.android.msky.app",// Umetrip
        "ctrip.android.view",          // Trip.com / Ctrip
        "com.tencent.androidqqmail",   // QQ Mail
        "com.netease.mail",            // NetEase Mail
        "com.google.android.gm",       // Gmail
        "com.microsoft.office.outlook",// Outlook
        "com.google.android.calendar", // Calendar
        "com.android.calendar"
    )

    private val exactRankMap: Map<String, Int> = buildMap {
        var rank = 0
        for (pkg in SOCIAL_PRIORITY_PACKAGES) put(pkg.lowercase(), rank++)
        rank = 100
        for (pkg in PAYMENT_PRIORITY_PACKAGES) put(pkg.lowercase(), rank++)
        rank = 200
        for (pkg in DAILY_LIFE_PRIORITY_PACKAGES) put(pkg.lowercase(), rank++)
    }

    /**
     * Returns an integer sort rank (smaller = higher priority).
     * 0..99: Social & Messaging
     * 100..199: Payment & Banking
     * 200..299: Delivery, Transit, Shopping, Mail, Calendar
     * 1000: Everything else
     */
    @JvmStatic
    fun priorityRank(packageName: String, label: String): Int {
        val pkgLower = packageName.lowercase()
        exactRankMap[pkgLower]?.let { return it }

        val labelLower = label.lowercase()
        // Fallback keyword matching for OEM SMS/Dialer/Social/Banking apps
        if (pkgLower.contains("mms") || pkgLower.contains("messaging") || labelLower == "信息" || labelLower == "短信") {
            return 45
        }
        if (pkgLower.contains("dialer") || pkgLower.contains("incallui") || labelLower == "电话") {
            return 46
        }
        if (labelLower.contains("支付") || labelLower.contains("银行") || pkgLower.contains("bank") || pkgLower.contains("wallet")) {
            return 180
        }
        if (labelLower.contains("外卖") || labelLower.contains("快递") || labelLower.contains("打车") ||
            labelLower.contains("日历") || labelLower.contains("邮件") || labelLower.contains("邮箱")
        ) {
            return 280
        }
        return 1000
    }
}
