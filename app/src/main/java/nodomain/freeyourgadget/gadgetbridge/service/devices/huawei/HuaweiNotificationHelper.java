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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei;

import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Notifications;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

/**
 * Encapsulates Huawei/Honor notification encoding, type mapping, UTF-8 byte-safe truncation,
 * and VitaBridge default-enable rules with minimal intrusion into upstream protocol files.
 */
public final class HuaweiNotificationHelper {
    public static final int DEFAULT_MAX_BODY_BYTES = 256;
    public static final int MAX_TITLE_BYTES = 128;
    public static final int MAX_SENDER_BYTES = 128;
    private static final int CONTENT_OVERHEAD_MARGIN_BYTES = 13;

    private HuaweiNotificationHelper() {
    }

    /**
     * Maps Gadgetbridge {@link NotificationType} to Huawei/Honor protocol messageType (0x02).
     * Defaults unknown/calendar/navigation/etc. to generic (0x7F) instead of SMS (0x02).
     */
    public static byte resolveNotificationType(@Nullable NotificationType type) {
        if (type == null) {
            return Notifications.NotificationType.generic;
        }
        if (type == NotificationType.GENERIC_SMS || type == NotificationType.GOOGLE_MESSENGER) {
            return Notifications.NotificationType.sms;
        }
        if ("generic_email".equals(type.getGenericType())) {
            return Notifications.NotificationType.email;
        }
        return Notifications.NotificationType.generic;
    }

    public static boolean isWeChatPackage(@Nullable String sourceAppId) {
        return "com.tencent.mm".equals(sourceAppId);
    }

    public static byte resolveVoipNotificationType(@Nullable String sourceAppId) {
        if (sourceAppId == null) {
            return Notifications.NotificationType.generic;
        }
        switch (sourceAppId) {
            case "com.tencent.mm":
                return Notifications.NotificationType.weChat;
            case "com.tencent.mobileqq":
                return Notifications.NotificationType.qq;
            case "com.whatsapp":
                return Notifications.NotificationType.whatsapp;
            case "com.facebook.orca":
                return Notifications.NotificationType.facebookMessenger;
            case "jp.naver.line.android":
                return Notifications.NotificationType.line;
            case "org.telegram.messenger":
                return Notifications.NotificationType.telegram;
            default:
                return Notifications.NotificationType.generic;
        }
    }

    public static byte resolveHonorVoipCallMarker(@Nullable String sourceAppId) {
        return (byte) (isWeChatPackage(sourceAppId)
                ? Notifications.TextType.weChatCall
                : Notifications.TextType.socialCall);
    }

    public static String resolveHonorVoipTitle(
            @Nullable String callerName,
            @Nullable String bodyText,
            @Nullable String sourceName
    ) {
        final String cleanCaller = callerName != null ? callerName.trim() : "";
        final String cleanBody = bodyText != null ? bodyText.trim() : "";
        final String cleanSource = sourceName != null ? sourceName.trim() : "";
        if (!cleanCaller.isEmpty() && !cleanCaller.equals(cleanBody)) {
            return cleanCaller;
        }
        if (cleanCaller.equals(cleanBody) && !cleanSource.isEmpty()) {
            return cleanSource;
        }
        if (!cleanCaller.isEmpty()) {
            return cleanCaller;
        }
        return cleanSource;
    }

    public static String resolveHonorVoipBody(
            @Nullable String callerName,
            @Nullable String notificationText
    ) {
        final String cleanText = notificationText != null ? notificationText.trim() : "";
        if (!cleanText.isEmpty()) {
            return cleanText;
        }
        return callerName != null ? callerName.trim() : "";
    }

    /**
     * Returns true when {@code phoneNumber} looks like a dialable SMS number (only phone-number
     * characters and at least 3 digits), preventing VoIP nicknames from being passed to SmsManager.
     */
    public static boolean isDialableSmsPhoneNumber(@Nullable String phoneNumber) {
        if (phoneNumber == null) {
            return false;
        }
        final String trimmed = phoneNumber.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        int digitCount = 0;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c >= '0' && c <= '9') {
                digitCount++;
            } else if (c != '+' && c != '-' && c != ' ' && c != '(' && c != ')' && c != '*' && c != '#') {
                return false;
            }
        }
        return digitCount >= 3;
    }

    /**
     * Resolves the effective UTF-8 byte budget for notification body text based on the device's
     * advertised {@code contentLength} constraint.
     */
    public static int resolveEffectiveBodyLimit(int deviceContentLength) {
        if (deviceContentLength <= 0) {
            return DEFAULT_MAX_BODY_BYTES;
        }
        if (deviceContentLength <= 16) {
            return deviceContentLength;
        }
        return Math.max(16, deviceContentLength - CONTENT_OVERHEAD_MARGIN_BYTES);
    }

    /**
     * Truncates a string so its UTF-8 encoded byte length does not exceed {@code maxBytes},
     * never splitting multi-byte UTF-8 sequences or UTF-16 surrogate pairs (e.g. Emoji).
     * When truncation occurs and {@code maxBytes > 3}, appends {@code "..."} within the budget.
     */
    @Nullable
    public static String truncateUtf8Bytes(@Nullable String text, int maxBytes) {
        if (text == null) {
            return null;
        }
        if (text.isEmpty() || maxBytes <= 0) {
            return "";
        }
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length <= maxBytes) {
            return text;
        }

        boolean appendEllipsis = maxBytes > 3;
        int budget = appendEllipsis ? (maxBytes - 3) : maxBytes;
        int usedBytes = 0;
        int index = 0;
        final int len = text.length();

        while (index < len) {
            int cp = text.codePointAt(index);
            int charCount = Character.charCount(cp);
            int cpBytes = utf8ByteLength(cp, charCount);
            if (usedBytes + cpBytes > budget) {
                break;
            }
            usedBytes += cpBytes;
            index += charCount;
        }

        String prefix = text.substring(0, index);
        return appendEllipsis ? (prefix + "...") : prefix;
    }

    private static int utf8ByteLength(int codePoint, int charCount) {
        if (charCount == 1 && Character.isSurrogate((char) codePoint)) {
            // Unpaired surrogate encodes as '?' (1 byte) in UTF-8.
            return 1;
        }
        if (codePoint <= 0x7F) {
            return 1;
        }
        if (codePoint <= 0x7FF) {
            return 2;
        }
        if (codePoint <= 0xFFFF) {
            return 3;
        }
        return 4;
    }

    @Nullable
    public static String resolveTitle(NotificationSpec spec, int deviceContentLength) {
        String title = firstNonBlank(spec.getTitle(), spec.getConversationTitle(), spec.getSourceName());
        if (title == null) {
            return null;
        }
        int limit = Math.min(MAX_TITLE_BYTES, resolveEffectiveBodyLimit(deviceContentLength));
        return truncateUtf8Bytes(title, limit);
    }

    @Nullable
    public static String resolveSender(NotificationSpec spec, int deviceContentLength) {
        String sender = firstNonBlank(spec.getSender(), spec.getConversationSender());
        if (sender == null) {
            return null;
        }
        int limit = Math.min(MAX_SENDER_BYTES, resolveEffectiveBodyLimit(deviceContentLength));
        return truncateUtf8Bytes(sender, limit);
    }

    @Nullable
    public static String resolveBody(NotificationSpec spec, int deviceContentLength) {
        String body = firstNonBlank(spec.getBody(), spec.getConversationBody());
        if (body == null) {
            return null;
        }
        return truncateUtf8Bytes(body, resolveEffectiveBodyLimit(deviceContentLength));
    }

    public static boolean isNotificationEnabledByDefault() {
        return VitaBridgeUiMode.isEnabled();
    }

    public static boolean isNotificationEnabled(SharedPreferences devicePrefs) {
        return devicePrefs.getBoolean(
                DeviceSettingsPreferenceConst.PREF_NOTIFICATION_ENABLE,
                isNotificationEnabledByDefault()
        );
    }

    @Nullable
    private static String firstNonBlank(@Nullable String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (String value : candidates) {
            if (value != null && !value.trim().isEmpty()) {
                return value;
            }
        }
        return null;
    }
}
