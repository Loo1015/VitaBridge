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

import android.app.Notification
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import java.util.Locale

/**
 * Brand-neutral helper for VoIP incoming call caller-name extraction and CallStyle /
 * Notification.Action call control PendingIntent lookup.
 */
object VitaBridgeVoipCallHelper {

    const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"
    const val EXTRA_ANSWER_INTENT = "android.answerIntent"

    private val GENERIC_CALL_LABELS = setOf(
        "语音通话",
        "视频通话",
        "音视频通话",
        "通话邀请",
        "语音通话邀请",
        "视频通话邀请",
        "来电",
        "通话中",
        "正在通话",
        "正在语音通话",
        "正在视频通话",
        "邀请你语音通话",
        "邀请你视频通话",
        "邀请你进行语音通话",
        "邀请你进行视频通话",
        "邀请你加入群通话",
        "incoming call",
        "incoming voice call",
        "incoming video call",
        "voice call",
        "video call",
        "ongoing call",
        "calling...",
        "calling",
    )

    private val KNOWN_IM_SELF_TITLES = setOf(
        "微信",
        "wechat",
        "qq",
        "企业微信",
        "钉钉",
        "飞书",
    )

    private val INVITE_PATTERNS = listOf(
        Regex("""^(.+?)[\s:：]*邀请你(?:进行|加入)?(?:群)?(?:语音|视频|音视频)?通话.*$"""),
        Regex("""^(.+?)\s+invites you to (?:a |an )?(?:group )?(?:voice|video|audio)?\s*call.*$""", RegexOption.IGNORE_CASE),
        Regex("""^(.+?)\s+is calling.*$""", RegexOption.IGNORE_CASE),
    )

    private val DECLINE_KEYWORDS = listOf(
        "挂断",
        "拒绝",
        "拒接",
        "结束通话",
        "结束",
        "取消",
        "decline",
        "reject",
        "hang up",
        "hangup",
        "end call",
        "dismiss",
        "refuse",
        "ablehnen",
        "auflegen",
        "refuser",
        "raccrocher",
        "rechazar",
        "colgar",
        "rifiuta",
        "riaggancia",
        "отклонить",
        "завершить",
    )

    private val DECLINE_WORD_REGEX = Regex("""\bend\b""", RegexOption.IGNORE_CASE)

    private val ANSWER_KEYWORDS = listOf(
        "接听",
        "接受",
        "接通",
        "answer",
        "accept",
        "pick up",
        "pickup",
        "annehmen",
        "répondre",
        "responder",
        "rispondi",
        "ответить",
    )

    data class VoipCallActions(
        val declineIntent: PendingIntent?,
        val hangUpIntent: PendingIntent?,
        val answerIntent: PendingIntent?,
    )

    data class ActiveVoipCall(
        val key: String?,
        val postTime: Long,
        val packageName: String,
        val isOngoing: Boolean,
        val actions: VoipCallActions,
    )

    @Volatile
    private var activeCall: ActiveVoipCall? = null

    @JvmStatic
    fun resolveCallerDisplay(
        packageName: String?,
        appName: String?,
        peopleName: String?,
        notiTitle: String?,
        notiText: String?,
        preferTitle: Boolean,
    ): String {
        val cleanPeople = peopleName?.trim()
        if (!cleanPeople.isNullOrEmpty()
            && !cleanPeople.startsWith("tel:", ignoreCase = true)
            && !cleanPeople.startsWith("mailto:", ignoreCase = true)
            && !isGenericLabel(cleanPeople, appName)
        ) {
            return cleanPeople
        }

        val primary = if (preferTitle) notiTitle else notiText
        val secondary = if (preferTitle) notiText else notiTitle

        if (!isGenericLabel(primary, appName)) {
            extractCallerFromText(primary, appName)?.let { return it }
        }
        if (!isGenericLabel(secondary, appName)) {
            extractCallerFromText(secondary, appName)?.let { return it }
        }

        val trimmedApp = appName?.trim()
        val trimmedText = notiText?.trim()
        if (!trimmedText.isNullOrEmpty() && !trimmedText.equals(trimmedApp, ignoreCase = true)) {
            return trimmedText
        }
        val trimmedTitle = notiTitle?.trim()
        if (!trimmedTitle.isNullOrEmpty()) {
            return trimmedTitle
        }
        if (!trimmedApp.isNullOrEmpty()) {
            return trimmedApp
        }
        return packageName?.trim().orEmpty()
    }

    private fun isGenericLabel(value: String?, appName: String?): Boolean {
        val trimmed = value?.trim()
        if (trimmed.isNullOrEmpty()) {
            return true
        }
        val lower = trimmed.lowercase(Locale.ROOT)
        val trimmedApp = appName?.trim()?.lowercase(Locale.ROOT)
        if (!trimmedApp.isNullOrEmpty() && lower == trimmedApp) {
            return true
        }
        if (lower in GENERIC_CALL_LABELS) {
            return true
        }
        if (lower in KNOWN_IM_SELF_TITLES && (trimmedApp.isNullOrEmpty() || lower == trimmedApp)) {
            return true
        }
        return false
    }

    private fun extractCallerFromText(raw: String?, appName: String?): String? {
        val trimmed = raw?.trim()?.trim(':', '：')?.trim()
        if (trimmed.isNullOrEmpty()) {
            return null
        }
        for (pattern in INVITE_PATTERNS) {
            val match = pattern.matchEntire(trimmed)
            if (match != null) {
                val candidate = match.groupValues[1].trim().trimEnd(':', '：').trim()
                if (candidate.isNotEmpty() && !isGenericLabel(candidate, appName)) {
                    return candidate
                }
            }
        }
        return trimmed
    }

    @JvmStatic
    fun extractCallActions(notification: Notification?, isOngoingCall: Boolean): VoipCallActions {
        if (notification == null) {
            return VoipCallActions(null, null, null)
        }
        val extras = notification.extras
        val extraDecline = getPendingIntentExtra(extras, EXTRA_DECLINE_INTENT)
        val extraHangUp = getPendingIntentExtra(extras, EXTRA_HANG_UP_INTENT)
        val extraAnswer = getPendingIntentExtra(extras, EXTRA_ANSWER_INTENT)

        var matchedDecline: PendingIntent? = null
        var matchedHangUp: PendingIntent? = null
        var matchedAnswer: PendingIntent? = null

        val eligibleActions = mutableListOf<Notification.Action>()
        val actions = notification.actions
        if (actions != null) {
            for (action in actions) {
                if (action == null || action.actionIntent == null) {
                    continue
                }
                val remoteInputs = action.remoteInputs
                if (remoteInputs != null && remoteInputs.isNotEmpty()) {
                    continue
                }
                eligibleActions.add(action)
                val title = action.title?.toString()?.trim().orEmpty()
                if (title.isEmpty()) {
                    continue
                }
                val lower = title.lowercase(Locale.ROOT)
                if (matchedDecline == null && isDeclineTitle(lower)) {
                    if (isOngoingCall) {
                        if (matchedHangUp == null) {
                            matchedHangUp = action.actionIntent
                        }
                    } else {
                        matchedDecline = action.actionIntent
                    }
                } else if (matchedAnswer == null && isAnswerTitle(lower)) {
                    matchedAnswer = action.actionIntent
                }
            }
        }

        if (eligibleActions.size == 1 && isOngoingCall && matchedHangUp == null && matchedDecline == null && matchedAnswer == null) {
            matchedHangUp = eligibleActions[0].actionIntent
        } else if (eligibleActions.size == 2) {
            val declineOrHangUp = matchedDecline ?: matchedHangUp
            if (matchedAnswer != null && declineOrHangUp == null) {
                val other = eligibleActions.firstOrNull { it.actionIntent != matchedAnswer }?.actionIntent
                if (isOngoingCall) {
                    matchedHangUp = other
                } else {
                    matchedDecline = other
                }
            } else if (declineOrHangUp != null && matchedAnswer == null) {
                matchedAnswer = eligibleActions.firstOrNull { it.actionIntent != declineOrHangUp }?.actionIntent
            }
        }

        return VoipCallActions(
            declineIntent = extraDecline ?: matchedDecline,
            hangUpIntent = extraHangUp ?: matchedHangUp,
            answerIntent = extraAnswer ?: matchedAnswer,
        )
    }

    private fun isDeclineTitle(lowerTitle: String): Boolean {
        for (kw in DECLINE_KEYWORDS) {
            if (lowerTitle.contains(kw)) {
                return true
            }
        }
        return DECLINE_WORD_REGEX.containsMatchIn(lowerTitle)
    }

    private fun isAnswerTitle(lowerTitle: String): Boolean {
        for (kw in ANSWER_KEYWORDS) {
            if (lowerTitle.contains(kw)) {
                return true
            }
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun getPendingIntentExtra(extras: Bundle?, key: String): PendingIntent? {
        if (extras == null) {
            return null
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(key, PendingIntent::class.java)
        } else {
            extras.getParcelable(key) as? PendingIntent
        }
    }

    @JvmStatic
    @Synchronized
    fun registerActiveCall(
        key: String?,
        postTime: Long,
        packageName: String,
        isOngoing: Boolean,
        actions: VoipCallActions,
    ) {
        activeCall = ActiveVoipCall(key, postTime, packageName, isOngoing, actions)
    }

    @JvmStatic
    @Synchronized
    fun clearActiveCallIfMatches(key: String?, postTime: Long): Boolean {
        val current = activeCall ?: return false
        val matchesKey = key != null && key == current.key
        val matchesPostTime = postTime != 0L && postTime == current.postTime
        if (matchesKey || matchesPostTime) {
            activeCall = null
            return true
        }
        return false
    }

    @JvmStatic
    @Synchronized
    fun clearActiveCall() {
        activeCall = null
    }

    @JvmStatic
    fun hasActiveCall(): Boolean = activeCall != null

    @JvmStatic
    fun getActiveCall(): ActiveVoipCall? = activeCall

    @JvmStatic
    fun resolveActionIntent(call: ActiveVoipCall?, isRejectOrEnd: Boolean): PendingIntent? {
        if (call == null) {
            return null
        }
        return if (isRejectOrEnd) {
            if (call.isOngoing) {
                call.actions.hangUpIntent ?: call.actions.declineIntent
            } else {
                call.actions.declineIntent ?: call.actions.hangUpIntent
            }
        } else {
            call.actions.answerIntent
        }
    }
}
