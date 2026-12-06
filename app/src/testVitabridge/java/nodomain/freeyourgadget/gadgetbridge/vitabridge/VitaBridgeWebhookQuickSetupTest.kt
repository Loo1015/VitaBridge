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

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWebhookQuickSetup.FailureReason
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWebhookQuickSetup.FriendlyFailureKind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWebhookQuickSetup.ParseResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWebhookQuickSetup.UrlValidationError
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeWebhookQuickSetupTest {

    private fun localizedContext(locale: Locale): Context {
        val base = RuntimeEnvironment.getApplication()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun parseConfig_parsesDirectSingleLineJson() {
        val raw = """{"url":"https://health.example.com/webhook","token":"tok_secret_9876","hmac":"hm_key_1234","interval":30}"""
        val result = VitaBridgeWebhookQuickSetup.parseConfig(raw)
        assertTrue(result is ParseResult.Success)
        val cfg = (result as ParseResult.Success).config
        assertEquals("https://health.example.com/webhook", cfg.url)
        assertEquals("health.example.com", cfg.hostDisplay)
        assertFalse(cfg.isCleartextHttp)
        assertEquals("tok_secret_9876", cfg.bearerToken)
        assertEquals("hm_key_1234", cfg.hmacSecret)
        assertEquals(30, cfg.intervalMinutes)
        assertFalse(cfg.isIntervalSnapped)
    }

    @Test
    fun parseConfig_extractsFencedJsonFromFullAiReplyIgnoringDummyJson() {
        val reply = """
            我已经帮你在 `~/vitabridge/` 部署好接收服务并测试通过，健康检查返回 `{"status":"ok"}`。

            ```json
            {"webhook_url":"http://192.168.1.50:8787/vb/hook","bearer_token":"abc123456789","hmac":false,"interval_minutes":"45"}
            ```

            本地长期保管目录：`~/vitabridge/`（含 `README.md` 和 `query.py`）。
        """.trimIndent()
        val result = VitaBridgeWebhookQuickSetup.parseConfig(reply)
        assertTrue(result is ParseResult.Success)
        val cfg = (result as ParseResult.Success).config
        assertEquals("http://192.168.1.50:8787/vb/hook", cfg.url)
        assertEquals("192.168.1.50:8787", cfg.hostDisplay)
        assertTrue(cfg.isCleartextHttp)
        assertEquals("abc123456789", cfg.bearerToken)
        assertEquals("", cfg.hmacSecret)
        assertEquals(30, cfg.intervalMinutes)
        assertTrue(cfg.isIntervalSnapped)
        assertEquals(45, cfg.rawIntervalMinutes)
    }

    @Test
    fun parseConfig_unwrapsNestedConfigObjectAndHandlesNullSecrets() {
        val raw = """{"vitabridge_webhook":{"endpoint":"https://sync.example.org:8443/in","authToken":"tok_xyz","signingSecret":null,"pushInterval":180}}"""
        val result = VitaBridgeWebhookQuickSetup.parseConfig(raw)
        assertTrue(result is ParseResult.Success)
        val cfg = (result as ParseResult.Success).config
        assertEquals("https://sync.example.org:8443/in", cfg.url)
        assertEquals("sync.example.org:8443", cfg.hostDisplay)
        assertEquals("tok_xyz", cfg.bearerToken)
        assertEquals("", cfg.hmacSecret)
        assertEquals(180, cfg.intervalMinutes)
    }

    @Test
    fun parseConfig_skipsPlaceholderJsonWhenRealJsonFollows() {
        val reply = """
            模板是 `{"url":"https://your-host/webhook","token":"your-bearer-token","hmac":"","interval":60}`。
            实际配置如下：
            ```json
            {"url":"https://real.example.net/hook","token":"real_tok_001","hmac":"","interval":60}
            ```
        """.trimIndent()
        val result = VitaBridgeWebhookQuickSetup.parseConfig(reply)
        assertTrue(result is ParseResult.Success)
        assertEquals("https://real.example.net/hook", (result as ParseResult.Success).config.url)
    }

    @Test
    fun parseConfig_parsesLabeledChinesePlainTextWithPlaceholders() {
        val text = """
            服务已启动，请填回手机：
            - **接收地址 (URL)**：`https://hook.example.com/vitabridge`
            - Bearer Token：`tok_live_42`
            - HMAC 签名密钥（如未启用写「留空」）：留空
            - 建议推送频率（默认 60 分钟）：3 小时
            - 本地长期保管目录：~/vitabridge/
        """.trimIndent()
        val result = VitaBridgeWebhookQuickSetup.parseConfig(text)
        assertTrue(result is ParseResult.Success)
        val cfg = (result as ParseResult.Success).config
        assertEquals("https://hook.example.com/vitabridge", cfg.url)
        assertEquals("tok_live_42", cfg.bearerToken)
        assertEquals("", cfg.hmacSecret)
        assertEquals(180, cfg.intervalMinutes)
    }

    @Test
    fun parseConfig_parsesWrappedSecretOnNextLine() {
        val text = """
            接收地址 (URL)：https://hook.example.com/vb
            Bearer Token：tok_wrapped_01
            HMAC 签名密钥：
            deadbeef0123456789abcdef01234567
            建议推送频率（默认 60 分钟）：60 分钟
        """.trimIndent()
        val result = VitaBridgeWebhookQuickSetup.parseConfig(text)
        assertTrue(result is ParseResult.Success)
        val cfg = (result as ParseResult.Success).config
        assertEquals("https://hook.example.com/vb", cfg.url)
        assertEquals("tok_wrapped_01", cfg.bearerToken)
        assertEquals("deadbeef0123456789abcdef01234567", cfg.hmacSecret)
        assertEquals(60, cfg.intervalMinutes)
    }

    @Test
    fun parseConfig_acceptsBareUrl() {
        val result = VitaBridgeWebhookQuickSetup.parseConfig("https://tail.example.ts.net/webhook")
        assertTrue(result is ParseResult.Success)
        val cfg = (result as ParseResult.Success).config
        assertEquals("https://tail.example.ts.net/webhook", cfg.url)
        assertEquals("", cfg.bearerToken)
        assertEquals("", cfg.hmacSecret)
        assertEquals(60, cfg.intervalMinutes)
    }

    @Test
    fun validateEndpointUrl_blocksLoopbackInvalidAndPlaceholderHosts() {
        assertEquals(UrlValidationError.LOOPBACK_HOST, VitaBridgeWebhookQuickSetup.validateEndpointUrl("http://localhost:8080/hook"))
        assertEquals(UrlValidationError.LOOPBACK_HOST, VitaBridgeWebhookQuickSetup.validateEndpointUrl("https://api.localhost/hook"))
        assertEquals(UrlValidationError.LOOPBACK_HOST, VitaBridgeWebhookQuickSetup.validateEndpointUrl("http://127.0.0.1:9000/hook"))
        assertEquals(UrlValidationError.LOOPBACK_HOST, VitaBridgeWebhookQuickSetup.validateEndpointUrl("http://127.0.1.1/hook"))
        assertEquals(UrlValidationError.LOOPBACK_HOST, VitaBridgeWebhookQuickSetup.validateEndpointUrl("http://[::1]:8080/hook"))
        assertEquals(UrlValidationError.LOOPBACK_HOST, VitaBridgeWebhookQuickSetup.validateEndpointUrl("http://0.0.0.0:8080/hook"))

        assertEquals(UrlValidationError.PLACEHOLDER_HOST, VitaBridgeWebhookQuickSetup.validateEndpointUrl("https://your-host/webhook"))
        assertEquals(UrlValidationError.INVALID_FORMAT, VitaBridgeWebhookQuickSetup.validateEndpointUrl("https://"))
        assertEquals(UrlValidationError.INVALID_FORMAT, VitaBridgeWebhookQuickSetup.validateEndpointUrl("ftp://example.com/hook"))
        assertEquals(UrlValidationError.INVALID_FORMAT, VitaBridgeWebhookQuickSetup.validateEndpointUrl("https://<my-host>/hook"))

        assertNull(VitaBridgeWebhookQuickSetup.validateEndpointUrl("https://health.example.com/webhook"))
        assertNull(VitaBridgeWebhookQuickSetup.validateEndpointUrl("http://192.168.0.105:8080/webhook"))
        assertNull(VitaBridgeWebhookQuickSetup.validateEndpointUrl("http://100.64.0.12:8787/webhook"))
    }

    @Test
    fun parseConfig_returnsExpectedFailureReasons() {
        assertEquals(ParseResult.Failure(FailureReason.EMPTY), VitaBridgeWebhookQuickSetup.parseConfig("   "))
        assertEquals(ParseResult.Failure(FailureReason.NO_CONFIG_FOUND), VitaBridgeWebhookQuickSetup.parseConfig("hello world"))
        assertEquals(ParseResult.Failure(FailureReason.MISSING_URL), VitaBridgeWebhookQuickSetup.parseConfig("""{"token":"abc","interval":60}"""))
        assertEquals(ParseResult.Failure(FailureReason.LOOPBACK_URL), VitaBridgeWebhookQuickSetup.parseConfig("""{"url":"http://127.0.0.1:8080/hook","token":"abc"}"""))
        assertEquals(
            ParseResult.Failure(FailureReason.LOOPBACK_URL),
            VitaBridgeWebhookQuickSetup.parseConfig(
                """
                搭好了，先把 4 项给你：
                接收地址 (URL)：http://127.0.0.1:8767/vitabridge
                Bearer Token：dummy_token_for_unit_test_only
                HMAC 签名密钥：dummy_hmac_for_unit_test_only
                建议推送频率（默认 60 分钟）：60 分钟
                """.trimIndent(),
            ),
        )
        assertEquals(ParseResult.Failure(FailureReason.INVALID_URL), VitaBridgeWebhookQuickSetup.parseConfig("""{"url":"ws://example.com/hook"}"""))
    }

    @Test
    fun maskSecret_neverExposesFullSecret() {
        assertEquals("", VitaBridgeWebhookQuickSetup.maskSecret(""))
        assertEquals("••••", VitaBridgeWebhookQuickSetup.maskSecret("a"))
        assertEquals("••••", VitaBridgeWebhookQuickSetup.maskSecret("1234"))
        assertEquals("••••56", VitaBridgeWebhookQuickSetup.maskSecret("123456"))
        assertEquals("••••7890", VitaBridgeWebhookQuickSetup.maskSecret("secret_1234567890"))
    }

    @Test
    fun classifyFailure_mapsHttpAndNetworkKinds() {
        assertEquals(FriendlyFailureKind.AUTH, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.AUTH, 401))
        assertEquals(FriendlyFailureKind.AUTH, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.SERVER, 403))
        assertEquals(FriendlyFailureKind.NOT_FOUND, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.SERVER, 404))
        assertEquals(FriendlyFailureKind.METHOD_NOT_ALLOWED, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.SERVER, 405))
        assertEquals(FriendlyFailureKind.SERVER_RETRYABLE, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.SERVER, 502))
        assertEquals(FriendlyFailureKind.NETWORK, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.NETWORK, null))
        assertEquals(FriendlyFailureKind.CONFIG, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.CONFIG, null))
        assertEquals(FriendlyFailureKind.GENERIC, VitaBridgeWebhookQuickSetup.classifyFailure(SinkErrorKind.UNKNOWN, 418))
    }

    @Test
    fun onboardingPrompts_preserveValidJsonExampleSchemaAndLocalStoragePolicy_inEnAndZh() {
        val requiredRecordKeys = listOf(
            "weight", "body_fat", "body_water_mass", "lean_body_mass", "bone_mass",
            "basal_metabolic_rate", "sleep_sessions", "heart_rate", "resting_heart_rate",
            "hrv_rmssd", "spo2", "steps", "exercise_sessions", "active_calories_burned",
            "total_calories_burned", "distance", "blood_pressure", "blood_glucose",
            "body_temperature", "skin_temperature", "respiratory_rate", "vo2_max",
            "hydration", "elevation_gained", "speed",
        )
        val requiredTokens = listOf(
            VitaBridgeWebhookClient.HEADER_SCHEMA,
            VitaBridgeWebhookClient.HEADER_KIND,
            VitaBridgeWebhookClient.HEADER_EVENT,
            VitaBridgeWebhookClient.HEADER_DELIVERY,
            VitaBridgeWebhookClient.HEADER_TIMESTAMP,
            VitaBridgeWebhookClient.HEADER_SIGNATURE,
            "sha256=",
            "test_ping",
            "scale_weighed",
            "morning_wakeup",
            "device_synced",
            "README.md",
            "raw/YYYY-MM-DD.jsonl",
            "health.db",
        )
        val expectedExample = """{"url":"https://your-host/webhook","token":"your-bearer-token","hmac":"","interval":60}"""

        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val ctx = localizedContext(locale)
            val prompt = VitaBridgeWebhookQuickSetup.buildOnboardingPrompt(ctx)
            assertTrue("Prompt ($locale) must contain real newlines", prompt.contains("\n### 5."))
            assertTrue("Prompt ($locale) must contain valid escaped JSON example", prompt.contains(expectedExample))
            // Verify example JSON parses strictly with org.json.JSONObject.
            val parsedExample = JSONObject(expectedExample)
            assertEquals(60, parsedExample.getInt("interval"))
            // Pasting the prompt itself must be rejected as PLACEHOLDER_URL (never auto-prefilled).
            assertEquals(
                "Prompt ($locale) itself must not auto-parse as a live config",
                ParseResult.Failure(FailureReason.PLACEHOLDER_URL),
                VitaBridgeWebhookQuickSetup.parseConfig(prompt),
            )
            for (token in requiredTokens + requiredRecordKeys) {
                assertTrue("Prompt ($locale) missing token: $token", prompt.contains(token))
            }
        }

        val zhPrompt = VitaBridgeWebhookQuickSetup.buildOnboardingPrompt(localizedContext(Locale.SIMPLIFIED_CHINESE))
        assertTrue(zhPrompt.contains("本地固定目录长期保管"))
        assertTrue(zhPrompt.contains("### 0. 动手前先检查入站可达性"))
        assertFalse("Chinese prompt should not instruct storing data into long-term memory", zhPrompt.contains("写入你的长期记忆"))

        val enPrompt = VitaBridgeWebhookQuickSetup.buildOnboardingPrompt(localizedContext(Locale.US))
        assertTrue(enPrompt.contains("### 0. Stop & check inbound reachability BEFORE writing any code"))
    }
}
