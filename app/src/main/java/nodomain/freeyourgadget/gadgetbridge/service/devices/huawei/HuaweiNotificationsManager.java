/*  Copyright (C) 2024 Me7c7, José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei;

import android.text.TextUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.Queue;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventNotificationControl;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Notifications;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendNotificationRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendNotificationRemoveRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendSMSReplyAck;

public class HuaweiNotificationsManager {
    private static final Logger LOG = LoggerFactory.getLogger(HuaweiNotificationsManager.class);

    private static final int NOTIFICATION_CACHE_CAPACITY = 32;

    private static final class CachedNotification {
        final NotificationSpec spec;
        final short msgId;

        CachedNotification(NotificationSpec spec, short msgId) {
            this.spec = spec;
            this.msgId = msgId;
        }
    }

    private final HuaweiSupportProvider support;
    private final Queue<CachedNotification> notificationSpecCache = new LinkedList<>();

    public HuaweiNotificationsManager(HuaweiSupportProvider support) {
        this.support = support;
    }

    private void addNotificationToCache(NotificationSpec notificationSpec, short msgId) {
        Iterator<CachedNotification> iterator = notificationSpecCache.iterator();
        while (iterator.hasNext()) {
            CachedNotification entry = iterator.next();
            if (entry.spec.getId() == notificationSpec.getId()) {
                iterator.remove();
            }
        }
        while (notificationSpecCache.size() >= NOTIFICATION_CACHE_CAPACITY) {
            notificationSpecCache.poll();
        }
        notificationSpecCache.offer(new CachedNotification(notificationSpec, msgId));
    }

    public static String getNotificationKey(NotificationSpec notificationSpec) {
        if(!TextUtils.isEmpty(notificationSpec.getKey())) {
            return notificationSpec.getKey();
        }
        return "0|" + notificationSpec.getSourceAppId() + "|" + notificationSpec.getId() + "||0";
    }

    public static String getCallSpecKey(CallSpec callSpec, int id) {
        if(!TextUtils.isEmpty(callSpec.getKey())) {
            return callSpec.getKey();
        }
        return "0|" + callSpec.getSourceAppId() + "|" + id + "||0";
    }

    public void onNotification(NotificationSpec notificationSpec) {
        SendNotificationRequest sendNotificationReq = new SendNotificationRequest(this.support);
        try {
            sendNotificationReq.buildNotificationTLVFromNotificationSpec(notificationSpec);
            if (!sendNotificationReq.hasPacket()) {
                return;
            }
            addNotificationToCache(notificationSpec, sendNotificationReq.getSentMsgId());
            sendNotificationReq.doPerform();
        } catch (IOException e) {
            LOG.error("Sending notification failed", e);
        }
    }

    public void onDeleteNotification(int id) {
        final boolean supportsExtendedRemove = support.getDeviceState().supportsNotificationsRepeatedNotify()
                || support.getDeviceState().supportsNotificationsRemoveSingle();
        final boolean supportsCompactRemove = support.getDeviceState().supportsNotificationRemoveCommand();
        if (!supportsExtendedRemove && !supportsCompactRemove) {
            LOG.info("Delete notification is not supported");
            return;
        }
        CachedNotification matched = null;
        Iterator<CachedNotification> iterator = notificationSpecCache.iterator();
        while (iterator.hasNext()) {
            CachedNotification entry = iterator.next();
            if (entry.spec.getId() == id) {
                matched = entry;
                iterator.remove();
                break;
            }
        }
        if (matched == null) {
            LOG.info("Notification {} is not found in cache", id);
            return;
        }

        final NotificationSpec notificationSpec = matched.spec;
        try {
            final SendNotificationRemoveRequest sendNotificationReq;
            if (supportsExtendedRemove) {
                sendNotificationReq = new SendNotificationRemoveRequest(this.support,
                        SendNotificationRequest.getNotificationType(notificationSpec.getType()), // notificationType
                        notificationSpec.getSourceAppId(),
                        getNotificationKey(notificationSpec),
                        id,
                        notificationSpec.getChannelId(),
                        notificationSpec.getCategory());
            } else {
                sendNotificationReq = new SendNotificationRemoveRequest(this.support,
                        SendNotificationRequest.getNotificationType(notificationSpec.getType()),
                        matched.msgId);
            }
            sendNotificationReq.doPerform();
        } catch (IOException e) {
            LOG.error("Sending notification remove failed", e);
        }
    }

    void onReplyResponse(Notifications.NotificationReply.ReplyResponse response) {
        LOG.info(" KEY: {}, Text: {}", response.key, response.text);
        if(!this.support.getDeviceState().supportsNotificationsReplyActions()) {
            LOG.info("Reply is not supported");
            return;
        }
        if (TextUtils.isEmpty(response.key) || TextUtils.isEmpty(response.text)) {
            LOG.info("Reply is empty");
            return;
        }

        NotificationSpec notificationSpec = null;
        if(response.type == 1) { // generic SMS notification reply. Find by phone number
            for (CachedNotification entry : notificationSpecCache) {
                if (response.key.equals(entry.spec.getPhoneNumber())) {
                    notificationSpec = entry.spec;
                    break;
                }
            }
        } else if(response.type == 2) {
            for (CachedNotification entry : notificationSpecCache) {
                if (getNotificationKey(entry.spec).equals(response.key)) {
                    notificationSpec = entry.spec;
                    break;
                }
            }
        } else {
            LOG.info("Reply type {} is not supported", response.type);
            return;
        }
        if (notificationSpec == null) {
            LOG.info("Notification for reply is not found");
            return;
        }
        final GBDeviceEventNotificationControl deviceEvtNotificationControl = new GBDeviceEventNotificationControl();
        deviceEvtNotificationControl.handle = notificationSpec.getId();
        deviceEvtNotificationControl.event = GBDeviceEventNotificationControl.Event.REPLY;
        deviceEvtNotificationControl.reply = response.text;
        if (notificationSpec.getType().equals(NotificationType.GENERIC_PHONE) ||
                (notificationSpec.getType().equals(NotificationType.GENERIC_SMS) && notificationSpec.getPhoneNumber() != null)) {
            deviceEvtNotificationControl.phoneNumber = notificationSpec.getPhoneNumber();
        } else {
            final boolean hasActions = (null != notificationSpec.getAttachedActions() && !notificationSpec.getAttachedActions().isEmpty());
            if (hasActions) {
                for (int i = 0; i < notificationSpec.getAttachedActions().size(); i++) {
                    final NotificationSpec.Action action = notificationSpec.getAttachedActions().get(i);
                    if (action.isReply()) {
                        deviceEvtNotificationControl.handle = action.getHandle(); //handle of wearable action is needed
                        break;
                    }
                }
            }
        }
        this.support.evaluateGBDeviceEvent(deviceEvtNotificationControl);
        if(response.type == 1) {
            // NOTE: send response only for SMS reply
            try {
                // 0xff - OK
                // 0x7f - error
                // TODO: get response from SMSManager. Send pending intent result.
                //    result can be one of the RESULT_ERROR_* from SmsManager. Not sure, need to check.
                //    currently always send OK.
                byte resultCode = (byte)0xff;
                SendSMSReplyAck sendNotificationReq = new SendSMSReplyAck(this.support, resultCode);
                sendNotificationReq.doPerform();
            } catch (IOException e) {
                LOG.error("Sending sns reply ACK", e);
            }
        }
    }

}
