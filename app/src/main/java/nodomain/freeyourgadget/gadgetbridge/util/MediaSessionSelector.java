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
package nodomain.freeyourgadget.gadgetbridge.util;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;

import androidx.annotation.Nullable;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;

/**
 * Shared, brand-neutral helper for choosing the media session that actually owns the music.
 *
 * <p>Android exposes multiple active sessions at once (browsers, video apps, messaging apps...).
 * Blindly taking {@code controllers.get(0)} lets a paused/empty background session hijack both
 * metadata and controls.  This class centralises a deterministic selection policy that is used by
 * {@link MediaManager}, the music-control receiver and the real-time session observer, so all
 * supported devices benefit from the same behaviour.</p>
 */
public final class MediaSessionSelector {
    private static volatile String lastActivePackageName;

    private MediaSessionSelector() {
    }

    public static void rememberPackage(@Nullable final String packageName) {
        lastActivePackageName = packageName;
    }

    @Nullable
    public static String getLastActivePackageName() {
        return lastActivePackageName;
    }

    static void resetLastActivePackageForTests() {
        lastActivePackageName = null;
    }

    public static boolean isPlayingOrBuffering(final int playbackState) {
        return playbackState == PlaybackState.STATE_PLAYING
                || playbackState == PlaybackState.STATE_BUFFERING;
    }

    public static boolean isPlayingOrBuffering(@Nullable final PlaybackState state) {
        return state != null && isPlayingOrBuffering(state.getState());
    }

    public static boolean hasNonBlankTrack(@Nullable final MusicSpec spec) {
        return spec != null && spec.getTrack() != null && !spec.getTrack().trim().isEmpty();
    }

    public static boolean hasNonBlankTitle(@Nullable final MediaMetadata metadata) {
        try {
            if (metadata == null || !metadata.containsKey(MediaMetadata.METADATA_KEY_TITLE)) {
                return false;
            }
            final CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
            return title != null && !title.toString().trim().isEmpty();
        } catch (final Exception e) {
            return false;
        }
    }

    /** Testable candidate model mirroring one active media controller. */
    static final class SessionCandidate {
        @Nullable
        final String packageName;
        final int playbackState;
        final boolean hasTitle;

        SessionCandidate(@Nullable final String packageName, final int playbackState, final boolean hasTitle) {
            this.packageName = packageName;
            this.playbackState = playbackState;
            this.hasTitle = hasTitle;
        }
    }

    /**
     * Returns the index of the best candidate, or -1 for an empty list. Priority order:
     * playing/buffering with title, playing/buffering, remembered package with title, remembered
     * package, any with title, index 0.
     */
    static int selectBestIndex(final List<SessionCandidate> candidates, @Nullable final String preferredPackageName) {
        if (candidates == null || candidates.isEmpty()) {
            return -1;
        }

        for (int i = 0; i < candidates.size(); i++) {
            final SessionCandidate candidate = candidates.get(i);
            if (isPlayingOrBuffering(candidate.playbackState) && candidate.hasTitle) {
                return i;
            }
        }
        for (int i = 0; i < candidates.size(); i++) {
            if (isPlayingOrBuffering(candidates.get(i).playbackState)) {
                return i;
            }
        }
        if (preferredPackageName != null) {
            for (int i = 0; i < candidates.size(); i++) {
                final SessionCandidate candidate = candidates.get(i);
                if (preferredPackageName.equals(candidate.packageName) && candidate.hasTitle) {
                    return i;
                }
            }
            for (int i = 0; i < candidates.size(); i++) {
                if (preferredPackageName.equals(candidates.get(i).packageName)) {
                    return i;
                }
            }
        }
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).hasTitle) {
                return i;
            }
        }
        return 0;
    }

    @Nullable
    public static MediaController selectBestController(@Nullable final List<MediaController> controllers,
                                                        @Nullable final String preferredPackageName) {
        if (controllers == null || controllers.isEmpty()) {
            return null;
        }
        final List<SessionCandidate> candidates = new java.util.ArrayList<>(controllers.size());
        for (final MediaController controller : controllers) {
            final PlaybackState playbackState = controller == null ? null : controller.getPlaybackState();
            final int state = playbackState == null ? PlaybackState.STATE_NONE : playbackState.getState();
            final boolean hasTitle = controller != null && hasNonBlankTitle(controller.getMetadata());
            final String packageName = controller == null ? null : controller.getPackageName();
            candidates.add(new SessionCandidate(packageName, state, hasTitle));
        }
        final int best = selectBestIndex(candidates, preferredPackageName);
        return best < 0 ? null : controllers.get(best);
    }

    /**
     * Resolves the best controller.  Propagates {@link SecurityException} so callers keep their
     * existing notification-permission logging behaviour.
     */
    @Nullable
    public static MediaController resolveController(final Context context) {
        final MediaSessionManager mediaSessionManager =
                (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (mediaSessionManager == null) {
            return null;
        }

        final List<MediaController> controllers = mediaSessionManager.getActiveSessions(
                new ComponentName(context, NotificationListener.class)
        );
        if (!controllers.isEmpty()) {
            final MediaController controller = selectBestController(controllers, lastActivePackageName);
            if (controller != null
                    && (isPlayingOrBuffering(controller.getPlaybackState())
                    || (lastActivePackageName == null && hasNonBlankTitle(controller.getMetadata())))) {
                rememberPackage(controller.getPackageName());
            }
            return controller;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            final MediaSession.Token mediaKeyEventSession = mediaSessionManager.getMediaKeyEventSession();
            if (mediaKeyEventSession != null) {
                return new MediaController(context, mediaKeyEventSession);
            }
        }
        return null;
    }
}
