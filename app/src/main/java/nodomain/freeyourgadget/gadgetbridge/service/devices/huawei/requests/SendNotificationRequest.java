/*  Copyright (C) 2024 Damien Gaignon, Martin.JM

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests;

import static nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiNotificationsManager.getCallSpecKey;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiNotificationsManager.getNotificationKey;

import android.text.TextUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Notifications;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiNotificationHelper;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;

public class SendNotificationRequest extends Request {
    private static final Logger LOG = LoggerFactory.getLogger(SendNotificationRequest.class);
    private static final byte HONOR_VOIP_TEXT_ENCODING_UTF8 = 0x02;

    private HuaweiPacket packet;
    private short sentMsgId = -1;
    private byte sentNotificationType = Notifications.NotificationType.generic;
    private boolean honorVoipNotification = false;

    public SendNotificationRequest(HuaweiSupportProvider support) {
        super(support);
        this.serviceId = Notifications.id;
        this.commandId = Notifications.NotificationActionRequest.id;
    }

    public short getSentMsgId() {
        return sentMsgId;
    }

    public byte getSentNotificationType() {
        return sentNotificationType;
    }

    public boolean isHonorVoipNotification() {
        return honorVoipNotification;
    }

    public boolean hasPacket() {
        return this.packet != null;
    }

    @androidx.annotation.VisibleForTesting
    public HuaweiPacket getPacket() {
        return this.packet;
    }

    public static boolean hasDisplayableText(String... values) {
        if (values == null) {
            return false;
        }
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public static byte getNotificationType(NotificationType type) {
        return HuaweiNotificationHelper.resolveNotificationType(type);
    }
    
    public void buildNotificationTLVFromNotificationSpec(NotificationSpec notificationSpec) {
        if (notificationSpec == null || !hasDisplayableText(
                notificationSpec.getTitle(),
                notificationSpec.getSender(),
                notificationSpec.getBody(),
                notificationSpec.getSubject(),
                notificationSpec.getConversationTitle(),
                notificationSpec.getConversationBody()
        )) {
            this.packet = null;
            this.sentMsgId = -1;
            LOG.info("Skipping empty Huawei notification packet for {}",
                    notificationSpec != null ? notificationSpec.getSourceAppId() : "null");
            return;
        }
        final int contentLength = supportProvider.getDeviceState().getContentLength();
        String title = HuaweiNotificationHelper.resolveTitle(notificationSpec, contentLength);
        String sender = HuaweiNotificationHelper.resolveSender(notificationSpec, contentLength);
        String body = HuaweiNotificationHelper.resolveBody(notificationSpec, contentLength);
        if (!hasDisplayableText(title, sender, body)) {
            this.packet = null;
            this.sentMsgId = -1;
            LOG.info("Skipping Huawei notification packet with blank resolved text for {}",
                    notificationSpec.getSourceAppId());
            return;
        }

        String replyKey = "";
        final boolean hasActions = (null != notificationSpec.getAttachedActions() && !notificationSpec.getAttachedActions().isEmpty());
        if (hasActions) {
            for (int i = 0; i < notificationSpec.getAttachedActions().size(); i++) {
                final NotificationSpec.Action action = notificationSpec.getAttachedActions().get(i);
                if (action.isReply()) {
                    //NOTE: store notification key instead action key. The watch returns this key so it is more easier to find action by notification key
                    replyKey = getNotificationKey(notificationSpec);
                    break;
                }
            }
        }

        Notifications.NotificationActionRequest.AdditionalParams params = new Notifications.NotificationActionRequest.AdditionalParams();

        params.supportsReply = supportProvider.getDeviceState().supportsNotificationsReply();
        params.supportsRepeatedNotify = supportProvider.getDeviceState().supportsNotificationsRepeatedNotify();
        params.supportsRemoveSingle = supportProvider.getDeviceState().supportsNotificationsRemoveSingle();
        params.supportsReplyActions = supportProvider.getDeviceState().supportsNotificationsReplyActions();
        params.supportsTimestamp = supportProvider.getDeviceState().supportsNotificationsAddIconTimestamp();

        params.notificationId = notificationSpec.getId();
        params.notificationKey = getNotificationKey(notificationSpec);
        params.replyKey = replyKey;
        params.channelId = notificationSpec.getChannelId();
        params.category = notificationSpec.getCategory();
        params.address = notificationSpec.getPhoneNumber();
        params.when = notificationSpec.getWhen();

        boolean pictureEnabled = GBApplication
                .getDeviceSpecificSharedPrefs(supportProvider.getDevice().getAddress())
                .getBoolean(DeviceSettingsPreferenceConst.PREF_NOTIFICATION_PICTURES_ENABLE, true);
        if(supportProvider.getDeviceState().supportsNotificationPicture() && !TextUtils.isEmpty(notificationSpec.getPicturePath()) && pictureEnabled) {
            params.pictureName = supportProvider.getHuaweiDataSyncNotificationPictures().getNameForPath(notificationSpec.getPicturePath());
        }

        ArrayList<Notifications.NotificationActionRequest.TextElement> content = new ArrayList<>();
        content.add(
                new Notifications.NotificationActionRequest.TextElement(
                        (byte)Notifications.TextType.title,
                        (byte)supportProvider.getDeviceState().getContentFormat(),
                        title)
        );
        content.add(
                new Notifications.NotificationActionRequest.TextElement(
                        (byte) Notifications.TextType.sender,
                        (byte)supportProvider.getDeviceState().getContentFormat(),
                        sender)
        );
        content.add(
                new Notifications.NotificationActionRequest.TextElement(
                        (byte) Notifications.TextType.text,
                        (byte)supportProvider.getDeviceState().getContentFormat(),
                        body)
        );

        this.sentMsgId = supportProvider.getNotificationId();
        this.packet = new Notifications.NotificationActionRequest(
                paramsProvider,
                this.sentMsgId,
                getNotificationType(notificationSpec.getType()),
                content,
                notificationSpec.getSourceAppId(),
                params
        );
    }

    public void buildNotificationTLVFromCallSpec(CallSpec callSpec) {
        this.honorVoipNotification = false;
        byte notificationType = callSpec.getCommand() == CallSpec.CALL_OUTGOING?Notifications.NotificationType.outgoingCall:Notifications.NotificationType.call;
        final String rawNumber = callSpec.getNumber();
        final boolean hasNumber = rawNumber != null && !rawNumber.trim().isEmpty();
        final int bodyLimit = HuaweiNotificationHelper.resolveEffectiveBodyLimit(supportProvider.getDeviceState().getContentLength());
        final String rawName = callSpec.getName();
        final String effectiveName = (rawName != null && !rawName.trim().isEmpty())
                ? rawName
                : (hasNumber ? rawNumber : "");
        final String callerName = HuaweiNotificationHelper.truncateUtf8Bytes(
                effectiveName,
                bodyLimit
        );

        final boolean useHonorVoipNotification = callSpec.isVoip()
                && callSpec.getCommand() == CallSpec.CALL_INCOMING
                && !callSpec.getCanControlCall()
                && supportProvider.getCoordinator() != null
                && supportProvider.getCoordinator().isNewHonorProtocol()
                && !supportProvider.getDeviceState().supportsVoipType1()
                && !supportProvider.getDeviceState().supportsVoipType2();
        if (useHonorVoipNotification) {
            notificationType = HuaweiNotificationHelper.resolveVoipNotificationType(callSpec.getSourceAppId());
            final String sourceAppId = callSpec.getSourceAppId();
            final String sourceName = callSpec.getSourceName();
            final String rawBody = HuaweiNotificationHelper.resolveHonorVoipBody(
                    effectiveName,
                    callSpec.getNotificationText()
            );
            final String rawTitle = HuaweiNotificationHelper.resolveHonorVoipTitle(
                    effectiveName,
                    rawBody,
                    sourceName
            );
            final String titleText = HuaweiNotificationHelper.truncateUtf8Bytes(rawTitle, bodyLimit);
            final String bodyText = HuaweiNotificationHelper.truncateUtf8Bytes(rawBody, bodyLimit);

            final ArrayList<Notifications.NotificationActionRequest.TextElement> content = new ArrayList<>();
            content.add(
                    new Notifications.NotificationActionRequest.TextElement(
                            (byte) Notifications.TextType.title,
                            HONOR_VOIP_TEXT_ENCODING_UTF8,
                            titleText)
            );
            content.add(
                    new Notifications.NotificationActionRequest.TextElement(
                            (byte) Notifications.TextType.text,
                            HONOR_VOIP_TEXT_ENCODING_UTF8,
                            bodyText)
            );
            if (sourceName != null && !sourceName.trim().isEmpty()) {
                content.add(
                        new Notifications.NotificationActionRequest.TextElement(
                                (byte) Notifications.TextType.appName,
                                HONOR_VOIP_TEXT_ENCODING_UTF8,
                                HuaweiNotificationHelper.truncateUtf8Bytes(sourceName, bodyLimit))
                );
            }
            content.add(
                    new Notifications.NotificationActionRequest.TextElement(
                            HuaweiNotificationHelper.resolveHonorVoipCallMarker(sourceAppId))
            );

            this.sentMsgId = supportProvider.getNotificationId();
            this.sentNotificationType = notificationType;
            this.honorVoipNotification = true;
            this.packet = new Notifications.NotificationActionRequest(
                    paramsProvider,
                    this.sentMsgId,
                    notificationType,
                    content,
                    sourceAppId,
                    null
            );
            return;
        }

        Notifications.NotificationActionRequest.AdditionalParams params = null;
        String sourceAppId = null;

        ArrayList<Notifications.NotificationActionRequest.TextElement> content = new ArrayList<>();
        content.add(
                new Notifications.NotificationActionRequest.TextElement(
                        (byte) Notifications.TextType.text,
                        Notifications.normalizeTextEncoding(supportProvider.getDeviceState().getContentFormat()),
                        callerName)
        );

        if(callSpec.isVoip() && callSpec.getCommand() == CallSpec.CALL_INCOMING) {
            sourceAppId = callSpec.getSourceAppId();
            params = new Notifications.NotificationActionRequest.AdditionalParams();

            params.supportsReply = supportProvider.getDeviceState().supportsNotificationsReply();
            params.supportsRepeatedNotify = supportProvider.getDeviceState().supportsNotificationsRepeatedNotify();
            params.supportsRemoveSingle = supportProvider.getDeviceState().supportsNotificationsRemoveSingle();
            params.supportsReplyActions = supportProvider.getDeviceState().supportsNotificationsReplyActions();
            params.supportsTimestamp = supportProvider.getDeviceState().supportsNotificationsAddIconTimestamp();

            params.notificationId = new Random().nextInt(Integer.MAX_VALUE - 1);
            params.notificationKey = getCallSpecKey(callSpec, params.notificationId);
            params.channelId = callSpec.getChannelId();
            if(supportProvider.getDeviceState().supportsVoipType3()) {
                params.category = "imcall";
            } else {
                params.category = callSpec.getCategory();
            }
            params.address = null;
            if(supportProvider.getDeviceState().supportsVoipType2()) {
                params.voipType = 1;
            }
            if (supportProvider.getDeviceState().supportsVoipType1() || supportProvider.getDeviceState().supportsVoipType2()) {
                notificationType = Notifications.NotificationType.generic;

                content.add(
                        new Notifications.NotificationActionRequest.TextElement(
                                (byte) Notifications.TextType.title,
                                (byte) supportProvider.getDeviceState().getContentFormat(),
                                callerName)
                );
                content.add(
                        new Notifications.NotificationActionRequest.TextElement(
                                (byte) Notifications.TextType.sender,
                                (byte) supportProvider.getDeviceState().getContentFormat(),
                                callerName)
                );
// TODO: Reject action, need to be parsed from the notification and added here. Then the watch send it back in the service id: 0x2  Command id: 0x11
//                content.add(
//                        new Notifications.NotificationActionRequest.TextElement(
//                                (byte) 8,
//                                (byte) supportProvider.getDeviceState().getContentFormat(),
//                                "REJECT_CALL")
//                );
            }
        }

        if (!callSpec.isVoip() && supportProvider.getDeviceState().supportsIncomingNumber() && hasNumber) {
            int numberLimit = supportProvider.getDeviceState().getIncomingNumberLength();
            if (numberLimit <= 0) {
                numberLimit = 64;
            }
            String truncatedNumber = HuaweiNotificationHelper.truncateUtf8Bytes(rawNumber, numberLimit);
            content.add(
                    new Notifications.NotificationActionRequest.TextElement(
                            (byte) Notifications.TextType.incomingNumber,
                            Notifications.normalizeTextEncoding(supportProvider.getDeviceState().getIncomingNumberFormat()),
                            truncatedNumber)
            );
        }

        this.sentMsgId = supportProvider.getNotificationId();
        this.sentNotificationType = notificationType;
        this.packet = new Notifications.NotificationActionRequest(
                paramsProvider,
                this.sentMsgId,
                notificationType,
                content,
                sourceAppId,
                params
        );
    }

    @Override
    protected List<byte[]> createRequest() throws RequestCreationException {
        if (this.packet == null) {
            return java.util.Collections.emptyList();
        }
        try {
            return this.packet.serialize();
        } catch (HuaweiPacket.CryptoException e) {
            throw new RequestCreationException(e);
        }
    }

    @Override
    protected void processResponse() {
        if (receivedPacket != null && receivedPacket.getTlv() != null && receivedPacket.getTlv().contains(0x7f)) {
            int resultCode = receivedPacket.getTlv().getInteger(0x7f, HuaweiConstants.RESULT_SUCCESS_INT);
            if (resultCode != HuaweiConstants.RESULT_SUCCESS_INT) {
                LOG.warn("Device rejected notification/call packet (msgId={}): resultCode={} (0x{})",
                        sentMsgId, resultCode, Integer.toHexString(resultCode));
                return;
            }
            LOG.debug("handle Notification (ok)");
            return;
        }
        LOG.debug("handle Notification");
    }
}
