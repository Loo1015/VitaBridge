package nodomain.freeyourgadget.gadgetbridge.externalevents;

import android.app.Notification;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Process;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;

import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.CompiledNotificationAppConfig;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationSettings;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NotificationListenerTest extends TestBase {

    @Test
    public void mediaIgnoresAppList_defaultsToTrue() {
        assertEquals("notification_media_ignores_application_list",
                NotificationListener.PREF_MEDIA_IGNORES_APP_LIST);
        assertTrue(NotificationListener.DEFAULT_MEDIA_IGNORES_APP_LIST);
    }

    @Test
    public void isOutsideNotificationTimes_samedayWindow_tooEarly_MustReturnTrue() {
        assertTrue(NotificationListener.isOutsideNotificationTimes(
            /* now= */ LocalTime.of(6, 0),
            /* start= */ LocalTime.of(7, 0),
            /* end= */ LocalTime.of(20, 0)
        ));
    }

    @Test
    public void isOutsideNotificationTimes_samedayWindow_withinWindow_MustReturnFalse() {
        assertFalse(NotificationListener.isOutsideNotificationTimes(
            /* now= */ LocalTime.of(10, 0),
            /* start= */ LocalTime.of(7, 0),
            /* end= */ LocalTime.of(20, 0)
        ));
    }

    @Test
    public void isOutsideNotificationTimes_samedayWindow_tooLate_MustReturnTrue() {
        assertTrue(NotificationListener.isOutsideNotificationTimes(
            /* now= */ LocalTime.of(21, 0),
            /* start= */ LocalTime.of(7, 0),
            /* end= */ LocalTime.of(20, 0)
        ));
    }

    @Test
    public void isOutsideNotificationTimes_crossMidnightWindow_tooEarly_MustReturnTrue() {
        assertTrue(NotificationListener.isOutsideNotificationTimes(
            /* now= */ LocalTime.of(18, 0),
            /* start= */ LocalTime.of(20, 0),
            /* end= */ LocalTime.of(7, 0)
        ));
    }

    @Test
    public void isOutsideNotificationTimes_crossMidnightWindow_withinWindow_MustReturnFalse() {
        assertFalse(NotificationListener.isOutsideNotificationTimes(
            /* now= */ LocalTime.of(21, 0),
            /* start= */ LocalTime.of(20, 0),
            /* end= */ LocalTime.of(7, 0)
        ));
        assertFalse(NotificationListener.isOutsideNotificationTimes(
            /* now= */ LocalTime.of(6, 0),
            /* start= */ LocalTime.of(20, 0),
            /* end= */ LocalTime.of(7, 0)
        ));
    }

    @Test
    public void isOutsideNotificationTimes_crossMidnightWindow_tooLate_MustReturnTrue() {
        assertTrue(NotificationListener.isOutsideNotificationTimes(
            /* now= */ LocalTime.of(8, 0),
            /* start= */ LocalTime.of(20, 0),
            /* end= */ LocalTime.of(7, 0)
        ));
    }

    @Test
    public void dissectNotificationTo_preservesStandardFieldsAndExtractsConversationMetadata() {
        final NotificationListener listener = new NotificationListener();
        final NotificationSpec spec = new NotificationSpec();

        final Person sender = new Person.Builder().setName("Alice").build();
        final Person user = new Person.Builder().setName("Me").build();
        final Notification notification = new NotificationCompat.Builder(getContext(), "test")
                .setContentTitle("Fallback title")
                .setContentText("Fallback body")
                .setStyle(new NotificationCompat.MessagingStyle(user)
                        .setConversationTitle("Family Group")
                        .addMessage("Latest message", System.currentTimeMillis(), sender))
                .build();
        final Bundle notificationExtras = NotificationCompat.getExtras(notification);
        final String standardTitle = notificationExtras.getCharSequence(Notification.EXTRA_TITLE).toString();
        final String standardBody = notificationExtras.getCharSequence(Notification.EXTRA_TEXT).toString();

        ReflectionHelpers.callInstanceMethod(
                listener,
                "dissectNotificationTo",
                ClassParameter.from(Notification.class, notification),
                ClassParameter.from(NotificationSpec.class, spec),
                ClassParameter.from(boolean.class, true)
        );

        assertEquals(standardTitle, spec.getTitle());
        assertEquals(standardBody, spec.getBody());
        assertEquals("Family Group", spec.getConversationTitle());
        assertEquals("Alice", spec.getConversationSender());
        assertEquals("Latest message", spec.getConversationBody());
    }

    @Test
    public void dissectNotificationTo_extractsConversationMetadataWithoutSenderOverride() {
        final NotificationListener listener = new NotificationListener();
        final NotificationSpec spec = new NotificationSpec();

        final Bundle extras = new Bundle();
        extras.putCharSequence(NotificationCompat.EXTRA_CONVERSATION_TITLE, "Chat Room");
        final Notification notification = new NotificationCompat.Builder(getContext(), "test")
                .setExtras(extras)
                .setStyle(new NotificationCompat.MessagingStyle(new Person.Builder().setName("Me").build())
                        .setConversationTitle("Chat Room")
                        .addMessage("Body text", System.currentTimeMillis(), new Person.Builder().setName("Bob").build()))
                .build();

        ReflectionHelpers.callInstanceMethod(
                listener,
                "dissectNotificationTo",
                ClassParameter.from(Notification.class, notification),
                ClassParameter.from(NotificationSpec.class, spec),
                ClassParameter.from(boolean.class, true)
        );

        assertEquals("Chat Room", spec.getConversationTitle());
        assertEquals("Bob", spec.getConversationSender());
        assertEquals("Body text", spec.getConversationBody());
        assertEquals(null, spec.getSender());
    }

    @Test
    public void populateNotificationIcon_preservesResourceOwner() {
        final Object previousVersion = ReflectionHelpers.getStaticField(Build.VERSION.class, "SDK_INT");
        try {
            ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", 28);

            final Notification notification = new Notification.Builder(getContext())
                    .setSmallIcon(Icon.createWithResource("com.example.owner", android.R.drawable.ic_dialog_info))
                    .build();
            final NotificationSpec spec = new NotificationSpec();

            NotificationListener.populateNotificationIcon(notification, "com.example.source", spec);

            assertEquals(android.R.drawable.ic_dialog_info, spec.getIconId());
            assertEquals("com.example.owner", spec.getIconPackageId());
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION.class, "SDK_INT", previousVersion);
        }
    }

    @Test
    public void populateNotificationIcon_usesSourceForLegacyResource() {
        final Notification notification = new Notification();
        notification.icon = android.R.drawable.ic_dialog_alert;
        final NotificationSpec spec = new NotificationSpec();

        NotificationListener.populateNotificationIcon(notification, "com.example.source", spec);

        assertEquals(android.R.drawable.ic_dialog_alert, spec.getIconId());
        assertEquals("com.example.source", spec.getIconPackageId());
    }

    @Test
    public void scheduleMusicUpdate_nullPlaybackState_onlyPostsMetadata() {
        final NotificationListener listener = Robolectric.buildService(NotificationListener.class).create().get();
        final List<Runnable> posted = new ArrayList<>();
        final Handler handler = recordingHandler(posted);
        ReflectionHelpers.setField(listener, "mHandler", handler);

        try {
            listener.scheduleMusicUpdate(new MusicSpec(), null);

            assertEquals(1, posted.size());
            assertNotNull(posted.get(0));
            assertNull(ReflectionHelpers.getField(listener, "mSetMusicStateRunnable"));
        } finally {
            handler.removeCallbacksAndMessages(null);
        }
    }

    @Test
    public void scheduleMusicUpdate_nullPlaybackState_removesPendingPlaybackCallback() {
        final NotificationListener listener = Robolectric.buildService(NotificationListener.class).create().get();
        final List<Runnable> posted = new ArrayList<>();
        final Handler handler = recordingHandler(posted);
        ReflectionHelpers.setField(listener, "mHandler", handler);

        try {
            listener.scheduleMusicUpdate(new MusicSpec(), new MusicStateSpec());
            assertEquals(2, posted.size());
            final Runnable previousState = ReflectionHelpers.getField(listener, "mSetMusicStateRunnable");
            assertNotNull(previousState);
            assertTrue(handler.hasCallbacks(previousState));

            listener.scheduleMusicUpdate(new MusicSpec(), null);

            assertEquals(3, posted.size());
            assertNull(ReflectionHelpers.getField(listener, "mSetMusicStateRunnable"));
            assertFalse(handler.hasCallbacks(previousState));
        } finally {
            handler.removeCallbacksAndMessages(null);
        }
    }

    @Test
    public void scheduleMusicUpdate_nullMusicSpec_onlyPostsPlaybackState() {
        final NotificationListener listener = Robolectric.buildService(NotificationListener.class).create().get();
        final List<Runnable> posted = new ArrayList<>();
        final Handler handler = recordingHandler(posted);
        ReflectionHelpers.setField(listener, "mHandler", handler);

        try {
            listener.scheduleMusicUpdate(new MusicSpec(), new MusicStateSpec());
            assertEquals(2, posted.size());
            final Runnable previousInfo = ReflectionHelpers.getField(listener, "mSetMusicInfoRunnable");
            assertNotNull(previousInfo);
            assertTrue(handler.hasCallbacks(previousInfo));

            final MusicStateSpec stopped = new MusicStateSpec();
            stopped.setState((byte) MusicStateSpec.STATE_STOPPED);
            listener.scheduleMusicUpdate(null, stopped);

            assertEquals(3, posted.size());
            assertNull(ReflectionHelpers.getField(listener, "mSetMusicInfoRunnable"));
            assertFalse(handler.hasCallbacks(previousInfo));
            assertNotNull(ReflectionHelpers.getField(listener, "mSetMusicStateRunnable"));
        } finally {
            handler.removeCallbacksAndMessages(null);
        }
    }

    private static Handler recordingHandler(final List<Runnable> posted) {
        return new Handler(Looper.getMainLooper()) {
            @Override
            public boolean sendMessageAtTime(final Message msg, final long uptimeMillis) {
                posted.add(msg.getCallback());
                return super.sendMessageAtTime(msg, uptimeMillis);
            }
        };
    }

    @Test
    public void hasDisplayableNotificationPayload_detectsBlankAndPopulatedNotifications() {
        final Notification blank = new NotificationCompat.Builder(getContext(), "test")
                .setContentTitle("   ")
                .setContentText("")
                .build();
        assertFalse(VitaBridgeNotificationWatchdog.hasDisplayableNotificationPayload(blank));
        assertFalse(VitaBridgeNotificationWatchdog.hasDisplayableNotificationPayload(null));

        final Notification withTitle = new NotificationCompat.Builder(getContext(), "test")
                .setContentTitle("Low battery")
                .build();
        assertTrue(VitaBridgeNotificationWatchdog.hasDisplayableNotificationPayload(withTitle));

        final Notification withBigText = new NotificationCompat.Builder(getContext(), "test")
                .setStyle(new NotificationCompat.BigTextStyle().bigText("19% remaining"))
                .build();
        assertTrue(VitaBridgeNotificationWatchdog.hasDisplayableNotificationPayload(withBigText));

        final Notification withInbox = new NotificationCompat.Builder(getContext(), "test")
                .setStyle(new NotificationCompat.InboxStyle().addLine("Line 1"))
                .build();
        assertTrue(VitaBridgeNotificationWatchdog.hasDisplayableNotificationPayload(withInbox));

        final Notification withMessaging = new NotificationCompat.Builder(getContext(), "test")
                .setStyle(new NotificationCompat.MessagingStyle(new Person.Builder().setName("Me").build())
                        .addMessage("Ping", System.currentTimeMillis(), new Person.Builder().setName("Alice").build()))
                .build();
        assertTrue(VitaBridgeNotificationWatchdog.hasDisplayableNotificationPayload(withMessaging));
    }

    @Test
    @Config(sdk = 26)
    public void isExplicitlySilentNotification_detectsAndroidXSetSilent() {
        final Notification silent = new NotificationCompat.Builder(getContext(), "test")
                .setContentTitle("Battery warning")
                .setContentText("19%")
                .setSilent(true)
                .build();
        assertTrue(VitaBridgeNotificationWatchdog.isExplicitlySilentNotification(silent));

        final Notification normal = new NotificationCompat.Builder(getContext(), "test")
                .setContentTitle("Chat")
                .setContentText("Hello")
                .build();
        assertFalse(VitaBridgeNotificationWatchdog.isExplicitlySilentNotification(normal));
    }

    @Test
    public void shouldIgnoreNotification_ignoresNoClearExceptFitnessApps() {
        final NotificationListener listener = Robolectric.buildService(NotificationListener.class).create().get();
        final NotificationSettings settings = NotificationSettings.Companion.fromPrefs(GBApplication.getPrefs());

        final Notification noClearNotif = new NotificationCompat.Builder(getContext(), "test")
                .setContentTitle("电量不足")
                .setContentText("剩余电量 19%")
                .build();
        noClearNotif.flags |= Notification.FLAG_NO_CLEAR;

        final StatusBarNotification systemManagerSbn = new StatusBarNotification(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager",
                1001,
                null,
                1000,
                0,
                0,
                noClearNotif,
                Process.myUserHandle(),
                System.currentTimeMillis()
        );
        final boolean ignoredSystemManager = ReflectionHelpers.callInstanceMethod(
                listener,
                "shouldIgnoreNotification",
                ClassParameter.from(StatusBarNotification.class, systemManagerSbn),
                ClassParameter.from(NotificationListenerService.RankingMap.class, null),
                ClassParameter.from(boolean.class, true),
                ClassParameter.from(boolean.class, false),
                ClassParameter.from(NotificationSettings.class, settings),
                ClassParameter.from(CompiledNotificationAppConfig.class, null)
        );
        assertTrue(ignoredSystemManager);

        final StatusBarNotification openTracksSbn = new StatusBarNotification(
                "de.dennisguse.opentracks",
                "de.dennisguse.opentracks",
                2001,
                null,
                1000,
                0,
                0,
                noClearNotif,
                Process.myUserHandle(),
                System.currentTimeMillis()
        );
        final boolean ignoredOpenTracks = ReflectionHelpers.callInstanceMethod(
                listener,
                "shouldIgnoreNotification",
                ClassParameter.from(StatusBarNotification.class, openTracksSbn),
                ClassParameter.from(NotificationListenerService.RankingMap.class, null),
                ClassParameter.from(boolean.class, true),
                ClassParameter.from(boolean.class, false),
                ClassParameter.from(NotificationSettings.class, settings),
                ClassParameter.from(CompiledNotificationAppConfig.class, null)
        );
        assertFalse(ignoredOpenTracks);

        final Notification clearableNotif = new NotificationCompat.Builder(getContext(), "test")
                .setContentTitle("New message")
                .setContentText("Hi there")
                .build();
        final StatusBarNotification chatSbn = new StatusBarNotification(
                "com.example.chat",
                "com.example.chat",
                3001,
                null,
                1000,
                0,
                0,
                clearableNotif,
                Process.myUserHandle(),
                System.currentTimeMillis()
        );
        final boolean ignoredChat = ReflectionHelpers.callInstanceMethod(
                listener,
                "shouldIgnoreNotification",
                ClassParameter.from(StatusBarNotification.class, chatSbn),
                ClassParameter.from(NotificationListenerService.RankingMap.class, null),
                ClassParameter.from(boolean.class, true),
                ClassParameter.from(boolean.class, false),
                ClassParameter.from(NotificationSettings.class, settings),
                ClassParameter.from(CompiledNotificationAppConfig.class, null)
        );
        assertFalse(ignoredChat);
    }
}
