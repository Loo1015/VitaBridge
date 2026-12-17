/*  Copyright (C) 2026 Loo1015

    This file is part of VitaBridge.

    VitaBridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    VitaBridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.externalevents;

import android.content.ComponentName;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.CompiledNotificationAppConfig;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRepository;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRules;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;
import nodomain.freeyourgadget.gadgetbridge.util.MediaManager;
import nodomain.freeyourgadget.gadgetbridge.util.MediaSessionSelector;

/**
 * Observes active {@link MediaSession}s in real time so play/pause/track changes that do not
 * re-post a notification still reach the watch.  Lifecycle is owned by {@link NotificationListener}:
 * {@link #start()} registers an {@link MediaSessionManager.OnActiveSessionsChangedListener} plus a
 * {@link MediaController.Callback} per session, and {@link #stop()} unregisters everything.
 */
public class MediaSessionObserver {
    private static final Logger LOG = LoggerFactory.getLogger(MediaSessionObserver.class);

    /** Emitted when a media change was observed. */
    public interface MusicUpdateCallback {
        void onMusicUpdate(@Nullable MusicSpec musicSpec, @Nullable MusicStateSpec stateSpec);
    }

    private final Context context;
    private final MusicUpdateCallback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<MediaSession.Token, MediaController> controllers = new HashMap<>();
    private final Map<MediaSession.Token, MediaController.Callback> callbacks = new HashMap<>();

    private MediaSessionManager mediaSessionManager;
    private MediaSessionManager.OnActiveSessionsChangedListener sessionListener;
    private boolean started = false;
    private boolean hadActiveSession = false;

    private MusicSpec lastMusicSpec = null;
    private MusicStateSpec lastMusicStateSpec = null;

    public MediaSessionObserver(final Context context, final MusicUpdateCallback callback) {
        this.context = context;
        this.callback = callback;
    }

    public void start() {
        final List<MediaController> initialSessions;
        synchronized (this) {
            if (started) {
                return;
            }
            final MediaSessionManager manager =
                    (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) {
                LOG.warn("MediaSessionManager unavailable; real-time media sync disabled");
                return;
            }

            final MediaSessionManager.OnActiveSessionsChangedListener listener = this::refreshSessions;
            try {
                manager.addOnActiveSessionsChangedListener(
                        listener, new ComponentName(context, NotificationListener.class), handler);
            } catch (final RuntimeException e) {
                LOG.warn("Failed to register OnActiveSessionsChangedListener - notification access missing?", e);
                return;
            }

            mediaSessionManager = manager;
            sessionListener = listener;
            started = true;

            List<MediaController> queried = null;
            try {
                queried = manager.getActiveSessions(
                        new ComponentName(context, NotificationListener.class));
            } catch (final RuntimeException e) {
                LOG.warn("Failed to enumerate active media sessions", e);
            }
            initialSessions = queried;
        }

        if (initialSessions != null) {
            refreshSessions(initialSessions);
        }
    }

    public synchronized void stop() {
        if (!started) {
            return;
        }
        started = false;
        if (mediaSessionManager != null && sessionListener != null) {
            try {
                mediaSessionManager.removeOnActiveSessionsChangedListener(sessionListener);
            } catch (final RuntimeException e) {
                LOG.debug("Failed to unregister OnActiveSessionsChangedListener", e);
            }
        }
        for (final Map.Entry<MediaSession.Token, MediaController> entry : controllers.entrySet()) {
            final MediaController.Callback cb = callbacks.get(entry.getKey());
            if (cb != null) {
                try {
                    entry.getValue().unregisterCallback(cb);
                } catch (final RuntimeException e) {
                    LOG.debug("Failed to unregister MediaController callback", e);
                }
            }
        }
        controllers.clear();
        callbacks.clear();
        mediaSessionManager = null;
        sessionListener = null;
        hadActiveSession = false;
        lastMusicSpec = null;
        lastMusicStateSpec = null;
    }

    private void refreshSessions(@Nullable final List<MediaController> sessions) {
        final PendingUpdate update;
        synchronized (this) {
            if (!started) {
                return;
            }
            final List<MediaController> active = filterAllowedSessions(sessions);
            attachCallbacks(active);
            update = computePendingUpdateLocked(active);
        }
        if (update != null) {
            callback.onMusicUpdate(update.musicSpec, update.stateSpec);
        }
    }

    private List<MediaController> filterAllowedSessions(@Nullable final List<MediaController> sessions) {
        final List<MediaController> active = new ArrayList<>();
        if (sessions != null) {
            for (final MediaController controller : sessions) {
                if (controller != null && isSessionAllowed(controller)) {
                    active.add(controller);
                }
            }
        }
        return active;
    }

    /** Honours the app allow/block rules only when the user explicitly disabled "media ignores list". */
    private boolean isSessionAllowed(final MediaController controller) {
        final boolean ignoresList = GBApplication.getPrefs().getBoolean(
                NotificationListener.PREF_MEDIA_IGNORES_APP_LIST,
                NotificationListener.DEFAULT_MEDIA_IGNORES_APP_LIST);
        if (ignoresList) {
            return true;
        }
        final CompiledNotificationAppConfig appConfig = NotificationAppRepository.INSTANCE.get(controller.getPackageName());
        return NotificationAppRules.INSTANCE.shouldSend(appConfig, NotificationAppRepository.INSTANCE.getDefaultAction());
    }

    private void attachCallbacks(final List<MediaController> active) {
        final List<MediaSession.Token> currentTokens = new ArrayList<>();
        for (final MediaController controller : active) {
            final MediaSession.Token token = controller.getSessionToken();
            currentTokens.add(token);
            if (!callbacks.containsKey(token)) {
                final MediaController.Callback cb = new MediaController.Callback() {
                    @Override
                    public void onPlaybackStateChanged(final PlaybackState state) {
                        handleSessionEvent();
                    }

                    @Override
                    public void onMetadataChanged(final android.media.MediaMetadata metadata) {
                        handleSessionEvent();
                    }

                    @Override
                    public void onSessionDestroyed() {
                        handleSessionEvent();
                    }
                };
                try {
                    controller.registerCallback(cb, handler);
                    callbacks.put(token, cb);
                } catch (final RuntimeException e) {
                    LOG.debug("Failed to register MediaController callback for {}", controller.getPackageName(), e);
                }
            }
        }
        for (final MediaSession.Token token : new ArrayList<>(callbacks.keySet())) {
            if (!currentTokens.contains(token)) {
                final MediaController.Callback cb = callbacks.remove(token);
                final MediaController controller = controllers.get(token);
                if (cb != null && controller != null) {
                    try {
                        controller.unregisterCallback(cb);
                    } catch (final RuntimeException e) {
                        LOG.debug("Failed to unregister MediaController callback", e);
                    }
                }
                controllers.remove(token);
            }
        }
        for (final MediaController controller : active) {
            controllers.put(controller.getSessionToken(), controller);
        }
    }

    private void handleSessionEvent() {
        final PendingUpdate update;
        synchronized (this) {
            if (!started) {
                return;
            }
            try {
                final List<MediaController> snapshot = mediaSessionManager == null
                        ? new ArrayList<>(controllers.values())
                        : mediaSessionManager.getActiveSessions(new ComponentName(context, NotificationListener.class));
                final List<MediaController> active = filterAllowedSessions(snapshot);
                attachCallbacks(active);
                update = computePendingUpdateLocked(active);
            } catch (final RuntimeException e) {
                LOG.debug("Failed to refresh media sessions on callback", e);
                return;
            }
        }
        if (update != null) {
            callback.onMusicUpdate(update.musicSpec, update.stateSpec);
        }
    }

    private static final class PendingUpdate {
        @Nullable final MusicSpec musicSpec;
        @Nullable final MusicStateSpec stateSpec;

        PendingUpdate(@Nullable final MusicSpec musicSpec, @Nullable final MusicStateSpec stateSpec) {
            this.musicSpec = musicSpec;
            this.stateSpec = stateSpec;
        }
    }

    @Nullable
    private PendingUpdate computePendingUpdateLocked(final List<MediaController> active) {
        final MediaController best = MediaSessionSelector.selectBestController(
                active, MediaSessionSelector.getLastActivePackageName());
        if (best == null) {
            if (hadActiveSession) {
                hadActiveSession = false;
                lastMusicSpec = null;
                lastMusicStateSpec = null;
                // Never pass a null MusicSpec to onSetMusicInfo: some watch drivers cannot handle it.
                // STATE_STOPPED is safe across all devices.
                final MusicStateSpec stopped = new MusicStateSpec();
                stopped.setState((byte) MusicStateSpec.STATE_STOPPED);
                return new PendingUpdate(null, stopped);
            }
            return null;
        }

        hadActiveSession = true;
        if (MediaSessionSelector.isPlayingOrBuffering(best.getPlaybackState())) {
            MediaSessionSelector.rememberPackage(best.getPackageName());
        }

        final MusicSpec musicSpec = MediaManager.extractMusicSpec(best.getMetadata());
        final MusicStateSpec stateSpec = MediaManager.extractMusicStateSpec(best.getPlaybackState());
        if (Objects.equals(lastMusicSpec, musicSpec) && Objects.equals(lastMusicStateSpec, stateSpec)) {
            return null;
        }
        lastMusicSpec = musicSpec;
        lastMusicStateSpec = stateSpec;
        return new PendingUpdate(musicSpec, stateSpec);
    }
}

