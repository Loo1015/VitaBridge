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
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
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
    public static final long PLAYBACK_CONTROL_ACTIONS = PlaybackState.ACTION_PLAY
            | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE
            | PlaybackState.ACTION_STOP;
    public static final long BRIEF_TAKEOVER_PROMOTION_MS = 3_000L;
    private static final int MAX_REMEMBERED_PACKAGES = 8;

    private static final Object LOCK = new Object();
    /** MRU stack: index 0 is the most recent player package. */
    private static final List<String> rememberedPackages = new ArrayList<>();
    @Nullable
    private static String pendingPackage;
    private static long pendingStartMs;

    interface Clock {
        long nowMs();
    }

    private static volatile Clock clock = SystemClock::elapsedRealtime;

    private MediaSessionSelector() {
    }

    static void setClockForTests(@Nullable final Clock testClock) {
        synchronized (LOCK) {
            clock = testClock == null ? SystemClock::elapsedRealtime : testClock;
        }
    }

    static void resetLastActivePackageForTests() {
        synchronized (LOCK) {
            rememberedPackages.clear();
            pendingPackage = null;
            pendingStartMs = 0L;
            clock = SystemClock::elapsedRealtime;
        }
    }

    private static long nowMs() {
        return clock.nowMs();
    }

    public static void rememberPackage(@Nullable final String packageName) {
        synchronized (LOCK) {
            promotePackageLocked(packageName);
        }
    }

    @Nullable
    public static String getLastActivePackageName() {
        synchronized (LOCK) {
            return rememberedPackages.isEmpty() ? null : rememberedPackages.get(0);
        }
    }

    /** Returns an unmodifiable snapshot of the remembered packages in MRU order. */
    public static List<String> getRememberedPackages() {
        synchronized (LOCK) {
            return Collections.unmodifiableList(new ArrayList<>(rememberedPackages));
        }
    }

    private static void promotePackageLocked(@Nullable final String packageName) {
        final String normalized = normalizePackage(packageName);
        if (normalized == null) {
            return;
        }
        rememberedPackages.remove(normalized);
        rememberedPackages.add(0, normalized);
        while (rememberedPackages.size() > MAX_REMEMBERED_PACKAGES) {
            rememberedPackages.remove(rememberedPackages.size() - 1);
        }
        if (normalized.equals(pendingPackage)) {
            pendingPackage = null;
            pendingStartMs = 0L;
        }
    }

    @Nullable
    private static String normalizePackage(@Nullable final String packageName) {
        if (packageName == null) {
            return null;
        }
        final String trimmed = packageName.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static boolean isPlayingOrBuffering(final int playbackState) {
        return playbackState == PlaybackState.STATE_PLAYING
                || playbackState == PlaybackState.STATE_BUFFERING;
    }

    public static boolean isPlayingOrBuffering(@Nullable final PlaybackState state) {
        return state != null && isPlayingOrBuffering(state.getState());
    }

    public static boolean hasPlaybackControls(@Nullable final PlaybackState state) {
        return state != null && (state.getActions() & PLAYBACK_CONTROL_ACTIONS) != 0;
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
        final boolean controllable;

        SessionCandidate(@Nullable final String packageName, final int playbackState, final boolean hasTitle) {
            this(packageName, playbackState, hasTitle, true);
        }

        SessionCandidate(@Nullable final String packageName, final int playbackState,
                         final boolean hasTitle, final boolean controllable) {
            this.packageName = packageName;
            this.playbackState = playbackState;
            this.hasTitle = hasTitle;
            this.controllable = controllable;
        }
    }

    static int selectBestIndex(final List<SessionCandidate> candidates, @Nullable final String preferredPackageName) {
        return selectBestIndex(candidates, preferredPackageName == null
                ? Collections.emptyList()
                : Collections.singletonList(preferredPackageName));
    }

    /**
     * Returns the index of the best candidate, or -1 for an empty list. Strict priority order:
     * playing/buffering with title and controls, playing/buffering with title, remembered MRU
     * package with title and controls, remembered MRU package with title, any with title and
     * controls, any with title, playing/buffering with controls, playing/buffering, any remembered
     * package, then index 0.
     */
    static int selectBestIndex(final List<SessionCandidate> candidates,
                               @Nullable final List<String> preferredPackages) {
        if (candidates == null || candidates.isEmpty()) {
            return -1;
        }

        int index = firstMatching(candidates, candidate ->
                isPlayingOrBuffering(candidate.playbackState) && candidate.hasTitle && candidate.controllable);
        if (index >= 0) {
            return index;
        }
        index = firstMatching(candidates, candidate ->
                isPlayingOrBuffering(candidate.playbackState) && candidate.hasTitle);
        if (index >= 0) {
            return index;
        }
        if (preferredPackages != null) {
            for (final String preferred : preferredPackages) {
                final String normalized = normalizePackage(preferred);
                if (normalized == null) {
                    continue;
                }
                index = firstMatching(candidates, candidate ->
                        normalized.equals(normalizePackage(candidate.packageName))
                                && candidate.hasTitle && candidate.controllable);
                if (index >= 0) {
                    return index;
                }
            }
            for (final String preferred : preferredPackages) {
                final String normalized = normalizePackage(preferred);
                if (normalized == null) {
                    continue;
                }
                index = firstMatching(candidates, candidate ->
                        normalized.equals(normalizePackage(candidate.packageName)) && candidate.hasTitle);
                if (index >= 0) {
                    return index;
                }
            }
        }
        index = firstMatching(candidates, candidate -> candidate.hasTitle && candidate.controllable);
        if (index >= 0) {
            return index;
        }
        index = firstMatching(candidates, candidate -> candidate.hasTitle);
        if (index >= 0) {
            return index;
        }
        index = firstMatching(candidates, candidate ->
                isPlayingOrBuffering(candidate.playbackState) && candidate.controllable);
        if (index >= 0) {
            return index;
        }
        index = firstMatching(candidates, candidate -> isPlayingOrBuffering(candidate.playbackState));
        if (index >= 0) {
            return index;
        }
        if (preferredPackages != null) {
            for (final String preferred : preferredPackages) {
                final String normalized = normalizePackage(preferred);
                if (normalized == null) {
                    continue;
                }
                index = firstMatching(candidates, candidate ->
                        normalized.equals(normalizePackage(candidate.packageName)));
                if (index >= 0) {
                    return index;
                }
            }
        }
        return 0;
    }

    private interface CandidatePredicate {
        boolean matches(SessionCandidate candidate);
    }

    private static int firstMatching(final List<SessionCandidate> candidates,
                                     final CandidatePredicate predicate) {
        for (int i = 0; i < candidates.size(); i++) {
            final SessionCandidate candidate = candidates.get(i);
            if (candidate != null && predicate.matches(candidate)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Unified selection and state tracking.  Must be called for every observed snapshot of active
     * sessions (or via the single-session notification fallback) so pending brief takeovers and
     * the MRU stack evolve consistently.
     */
    static int selectAndTrackIndex(final List<SessionCandidate> candidates, final long nowMs) {
        synchronized (LOCK) {
            if (pendingPackage != null) {
                SessionCandidate firstMatch = null;
                SessionCandidate titledMatch = null;
                SessionCandidate playingMatch = null;
                SessionCandidate playingTitledMatch = null;
                if (candidates != null) {
                    for (final SessionCandidate candidate : candidates) {
                        if (candidate == null
                                || !pendingPackage.equals(normalizePackage(candidate.packageName))) {
                            continue;
                        }
                        if (firstMatch == null) {
                            firstMatch = candidate;
                        }
                        if (titledMatch == null && candidate.hasTitle) {
                            titledMatch = candidate;
                        }
                        if (isPlayingOrBuffering(candidate.playbackState)) {
                            if (candidate.hasTitle) {
                                playingTitledMatch = candidate;
                                break;
                            }
                            if (playingMatch == null) {
                                playingMatch = candidate;
                            }
                        }
                    }
                }
                final SessionCandidate match = playingTitledMatch != null
                        ? playingTitledMatch
                        : (playingMatch != null ? playingMatch : (titledMatch != null ? titledMatch : firstMatch));
                if (match == null) {
                    pendingPackage = null;
                    pendingStartMs = 0L;
                } else {
                    final boolean playing = isPlayingOrBuffering(match.playbackState);
                    final boolean sustained = match.hasTitle
                            && (nowMs - pendingStartMs) >= BRIEF_TAKEOVER_PROMOTION_MS;
                    if (!playing) {
                        if (sustained) {
                            promotePackageLocked(pendingPackage);
                        }
                        pendingPackage = null;
                        pendingStartMs = 0L;
                    } else if (sustained) {
                        promotePackageLocked(pendingPackage);
                        pendingPackage = null;
                        pendingStartMs = 0L;
                    }
                }
            }

            final int bestIndex = selectBestIndex(candidates, new ArrayList<>(rememberedPackages));
            if (bestIndex < 0) {
                return -1;
            }

            final SessionCandidate best = candidates.get(bestIndex);
            final String bestPackage = best == null ? null : normalizePackage(best.packageName);
            final boolean titled = best != null && best.hasTitle;
            if (bestPackage != null && titled) {
                if (isPlayingOrBuffering(best.playbackState)) {
                    if (rememberedPackages.isEmpty() || bestPackage.equals(rememberedPackages.get(0))) {
                        promotePackageLocked(bestPackage);
                    } else if (!bestPackage.equals(pendingPackage)) {
                        pendingPackage = bestPackage;
                        pendingStartMs = nowMs;
                    }
                } else if (rememberedPackages.isEmpty()) {
                    // Cold-start paused titled session: remember it immediately.
                    promotePackageLocked(bestPackage);
                }
            }
            return bestIndex;
        }
    }

    /**
     * Fallback used by {@code NotificationListener} when active sessions cannot be enumerated.
     * Applies the same title protection and 3-second brief-takeover rules.
     */
    public static void observeSingleSession(@Nullable final String packageName,
                                            @Nullable final PlaybackState playbackState,
                                            @Nullable final MediaMetadata metadata) {
        observeSingleSession(packageName, playbackState, metadata, nowMs());
    }

    static void observeSingleSession(@Nullable final String packageName,
                                     @Nullable final PlaybackState playbackState,
                                     @Nullable final MediaMetadata metadata,
                                     final long nowMs) {
        final int state = playbackState == null ? PlaybackState.STATE_NONE : playbackState.getState();
        final SessionCandidate candidate = new SessionCandidate(
                packageName, state, hasNonBlankTitle(metadata), hasPlaybackControls(playbackState));
        selectAndTrackIndex(Collections.singletonList(candidate), nowMs);
    }

    @Nullable
    public static MediaController selectBestController(@Nullable final List<MediaController> controllers,
                                                        @Nullable final String preferredPackageName) {
        if (controllers == null || controllers.isEmpty()) {
            return null;
        }
        final List<SessionCandidate> candidates = buildCandidates(controllers);
        final int best = selectBestIndex(candidates, preferredPackageName);
        return best < 0 ? null : controllers.get(best);
    }

    /**
     * Selects the best controller and advances the shared MRU / brief-takeover state machine.
     */
    @Nullable
    public static MediaController selectAndTrackController(@Nullable final List<MediaController> controllers) {
        final long now = nowMs();
        if (controllers == null || controllers.isEmpty()) {
            selectAndTrackIndex(Collections.emptyList(), now);
            return null;
        }
        final List<SessionCandidate> candidates = buildCandidates(controllers);
        final int best = selectAndTrackIndex(candidates, now);
        return best < 0 ? null : controllers.get(best);
    }

    private static List<SessionCandidate> buildCandidates(final List<MediaController> controllers) {
        final List<SessionCandidate> candidates = new ArrayList<>(controllers.size());
        for (final MediaController controller : controllers) {
            final PlaybackState playbackState = controller == null ? null : controller.getPlaybackState();
            final int state = playbackState == null ? PlaybackState.STATE_NONE : playbackState.getState();
            final boolean hasTitle = controller != null && hasNonBlankTitle(controller.getMetadata());
            final String packageName = controller == null ? null : controller.getPackageName();
            candidates.add(new SessionCandidate(packageName, state, hasTitle,
                    hasPlaybackControls(playbackState)));
        }
        return candidates;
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
        final MediaController selected = selectAndTrackController(controllers);
        if (selected != null) {
            return selected;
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
