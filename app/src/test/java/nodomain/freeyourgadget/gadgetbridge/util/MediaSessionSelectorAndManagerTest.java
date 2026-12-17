package nodomain.freeyourgadget.gadgetbridge.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class MediaSessionSelectorAndManagerTest extends TestBase {

    @After
    public void resetSelector() {
        MediaSessionSelector.resetLastActivePackageForTests();
    }

    private static MediaSessionSelector.SessionCandidate candidate(
            final String pkg, final int state, final boolean hasTitle) {
        return new MediaSessionSelector.SessionCandidate(pkg, state, hasTitle);
    }

    private static MediaSessionSelector.SessionCandidate candidate(
            final String pkg, final int state, final boolean hasTitle, final boolean controllable) {
        return new MediaSessionSelector.SessionCandidate(pkg, state, hasTitle, controllable);
    }

    private static PlaybackState playbackState(final long actions) {
        return new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1.0f)
                .setActions(actions)
                .build();
    }

    private static void rememberAudiobookColdStart(final long nowMs) {
        final int index = MediaSessionSelector.selectAndTrackIndex(
                Collections.singletonList(candidate("com.audiobook", PlaybackState.STATE_PAUSED, true)),
                nowMs);
        assertEquals(0, index);
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void prefersPlayingWithTitleOverPausedIndexZero() {
        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.paused.browser", PlaybackState.STATE_PAUSED, true),
                candidate("com.music.app", PlaybackState.STATE_PLAYING, true));
        assertEquals(1, MediaSessionSelector.selectBestIndex(candidates, (String) null));
    }

    @Test
    public void prefersBufferingWithTitleOverPausedRememberedPackage() {
        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.remembered", PlaybackState.STATE_PAUSED, true),
                candidate("com.buffering.music", PlaybackState.STATE_BUFFERING, true));
        assertEquals(1, MediaSessionSelector.selectBestIndex(candidates, "com.remembered"));
    }

    @Test
    public void whenNonePlayingPrefersRememberedPackageOverUnrelatedIndexZero() {
        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.unrelated", PlaybackState.STATE_PAUSED, true),
                candidate("com.remembered", PlaybackState.STATE_PAUSED, true));
        assertEquals(1, MediaSessionSelector.selectBestIndex(candidates, "com.remembered"));
    }

    @Test
    public void whenNoRememberedMatchPrefersTitleOverEmptyMetadata() {
        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.empty", PlaybackState.STATE_PAUSED, false),
                candidate("com.with.title", PlaybackState.STATE_PAUSED, true));
        assertEquals(1, MediaSessionSelector.selectBestIndex(candidates, (String) null));
    }

    @Test
    public void emptyCandidateListReturnsMinusOne() {
        assertEquals(-1, MediaSessionSelector.selectBestIndex(new ArrayList<>(), (String) null));
    }

    @Test
    public void extractMusicStateSpecMapsBufferingToPlaying() {
        final PlaybackState.Builder builder = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_BUFFERING, 0, 1.0f);
        final MusicStateSpec stateSpec = MediaManager.extractMusicStateSpec(builder.build());
        assertEquals(MusicStateSpec.STATE_PLAYING, stateSpec.getState());
    }

    @Test
    public void onSetMusicInfoResetsPositionButPreservesPausedState() {
        final MediaManager manager = new MediaManager(getContext());
        final MusicStateSpec paused = new MusicStateSpec();
        paused.setState((byte) MusicStateSpec.STATE_PAUSED);
        paused.setPosition(42);
        manager.onSetMusicState(paused);

        final MusicSpec spec = new MusicSpec();
        spec.setTrack("New track");
        manager.onSetMusicInfo(spec);

        final MusicStateSpec after = manager.getBufferMusicStateSpec();
        assertEquals(MusicStateSpec.STATE_PAUSED, after.getState());
        assertEquals(0, after.getPosition());
    }

    @Test
    public void untitledPlayingShellDoesNotHijackRememberedPausedPlayer() {
        rememberAudiobookColdStart(0L);

        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.shell", PlaybackState.STATE_PLAYING, false, false));
        assertEquals(0, MediaSessionSelector.selectAndTrackIndex(candidates, 1000L));
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());

        final List<MediaSessionSelector.SessionCandidate> controllableShell = Arrays.asList(
                candidate("com.shell", PlaybackState.STATE_PLAYING, false, true),
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true));
        assertEquals(1, MediaSessionSelector.selectAndTrackIndex(controllableShell, 2000L));
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void untitledUncontrollableShellDoesNotHijackPausedPlayerButPlayingFallbackSelected() {
        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.shell", PlaybackState.STATE_PLAYING, false, false));
        assertEquals(0, MediaSessionSelector.selectAndTrackIndex(candidates, 0L));

        MediaSessionSelector.resetLastActivePackageForTests();
        final List<MediaSessionSelector.SessionCandidate> onlyUntitledPlaying = Collections.singletonList(
                candidate("com.shell", PlaybackState.STATE_PLAYING, false, false));
        assertEquals(0, MediaSessionSelector.selectAndTrackIndex(onlyUntitledPlaying, 1000L));
        assertNull(MediaSessionSelector.getLastActivePackageName());
        assertTrue(MediaSessionSelector.getRememberedPackages().isEmpty());
    }

    @Test
    public void playingTitledWithControlsBeatsPlayingTitledWithoutControls() {
        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.no.controls", PlaybackState.STATE_PLAYING, true, false),
                candidate("com.with.controls", PlaybackState.STATE_PLAYING, true, true));
        assertEquals(1, MediaSessionSelector.selectBestIndex(candidates, (String) null));
    }

    @Test
    public void briefTakeoverIsSelectableWhilePlayingButNotPromotedAfterPause() {
        final AtomicLong clock = new AtomicLong(0L);
        MediaSessionSelector.setClockForTests(clock::get);
        rememberAudiobookColdStart(0L);

        clock.set(10_000L);
        final List<MediaSessionSelector.SessionCandidate> playing = Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true));
        assertEquals(1, MediaSessionSelector.selectAndTrackIndex(playing, clock.get()));

        clock.set(11_500L);
        final List<MediaSessionSelector.SessionCandidate> paused = Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PAUSED, true, true));
        assertEquals(0, MediaSessionSelector.selectAndTrackIndex(paused, clock.get()));
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void sustainedTakeoverIsPromotedAtPauseAndKeepsPreviousAsFallback() {
        final AtomicLong clock = new AtomicLong(0L);
        MediaSessionSelector.setClockForTests(clock::get);
        rememberAudiobookColdStart(0L);

        clock.set(10_000L);
        assertEquals(1, MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get()));

        clock.set(20_000L);
        assertEquals(1, MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PAUSED, true, true)), clock.get()));
        assertEquals(Arrays.asList("com.bilibili", "com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void mruFallbackStackReturnsToAudiobookWhenSecondarySessionDisappears() {
        final AtomicLong clock = new AtomicLong(0L);
        MediaSessionSelector.setClockForTests(clock::get);
        rememberAudiobookColdStart(0L);

        clock.set(10_000L);
        MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get());
        clock.set(20_000L);
        MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PAUSED, true, true)), clock.get());
        assertEquals(Arrays.asList("com.bilibili", "com.audiobook"),
                MediaSessionSelector.getRememberedPackages());

        clock.set(21_000L);
        final int index = MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.unrelated.browser", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true)), clock.get());
        assertEquals(1, index);
    }

    @Test
    public void pendingTakeoverClearedWhenSessionDisappearsBeforeGracePeriod() {
        final AtomicLong clock = new AtomicLong(0L);
        MediaSessionSelector.setClockForTests(clock::get);
        rememberAudiobookColdStart(0L);

        clock.set(1_000L);
        MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get());

        clock.set(1_500L);
        MediaSessionSelector.selectAndTrackIndex(Collections.singletonList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true)), clock.get());

        clock.set(21_000L);
        assertEquals(1, MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get()));

        clock.set(21_500L);
        assertEquals(0, MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PAUSED, true, true)), clock.get()));
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void coldStartPlayingAndPausedTitledSessionsAreRememberedImmediately() {
        final int playingIndex = MediaSessionSelector.selectAndTrackIndex(Collections.singletonList(
                candidate("com.music", PlaybackState.STATE_PLAYING, true, true)), 0L);
        assertEquals(0, playingIndex);
        assertEquals(Collections.singletonList("com.music"),
                MediaSessionSelector.getRememberedPackages());

        MediaSessionSelector.resetLastActivePackageForTests();
        final int pausedIndex = MediaSessionSelector.selectAndTrackIndex(Collections.singletonList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true)), 0L);
        assertEquals(0, pausedIndex);
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void hasPlaybackControlsChecksSupportedActionsAndRejectsNull() {
        assertFalse(MediaSessionSelector.hasPlaybackControls(null));
        assertFalse(MediaSessionSelector.hasPlaybackControls(playbackState(0L)));
        assertFalse(MediaSessionSelector.hasPlaybackControls(playbackState(PlaybackState.ACTION_SKIP_TO_NEXT)));
        assertTrue(MediaSessionSelector.hasPlaybackControls(playbackState(PlaybackState.ACTION_PLAY)));
        assertTrue(MediaSessionSelector.hasPlaybackControls(playbackState(PlaybackState.ACTION_PAUSE)));
        assertTrue(MediaSessionSelector.hasPlaybackControls(playbackState(PlaybackState.ACTION_PLAY_PAUSE)));
        assertTrue(MediaSessionSelector.hasPlaybackControls(playbackState(PlaybackState.ACTION_STOP)));
    }

    @Test
    public void observeSingleSessionNeverPromotesUntitledShell() {
        final PlaybackState playing = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1.0f)
                .setActions(PlaybackState.ACTION_PLAY_PAUSE)
                .build();
        MediaSessionSelector.observeSingleSession("com.shell", playing, null, 0L);
        assertTrue(MediaSessionSelector.getRememberedPackages().isEmpty());

        final MediaMetadata title = new MediaMetadata.Builder()
                .putText(MediaMetadata.METADATA_KEY_TITLE, "Audiobook")
                .build();
        MediaSessionSelector.observeSingleSession("com.audiobook", playing, title, 1000L);
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void emptyActiveControllersClearsPendingBriefTakeover() {
        final AtomicLong clock = new AtomicLong(0L);
        MediaSessionSelector.setClockForTests(clock::get);
        rememberAudiobookColdStart(0L);

        clock.set(1_000L);
        MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get());

        // All sessions disappear: selectAndTrackController(empty) must still clear pending takeover.
        clock.set(1_500L);
        assertNull(MediaSessionSelector.selectAndTrackController(Collections.emptyList()));

        // Reopening Bilibili much later must start a fresh 3-second timer rather than promoting immediately.
        clock.set(20_000L);
        assertEquals(1, MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get()));

        clock.set(20_500L);
        assertEquals(0, MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PAUSED, true, true)), clock.get()));
        assertEquals(Collections.singletonList("com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }

    @Test
    public void pendingPackageWithMultipleSessionsPrefersPlayingTitledSession() {
        final AtomicLong clock = new AtomicLong(0L);
        MediaSessionSelector.setClockForTests(clock::get);
        rememberAudiobookColdStart(0L);

        clock.set(1_000L);
        MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get());

        // Same package exposes an untitled playing helper session before its titled playing session.
        clock.set(5_000L);
        assertEquals(2, MediaSessionSelector.selectAndTrackIndex(Arrays.asList(
                candidate("com.audiobook", PlaybackState.STATE_PAUSED, true, true),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, false, false),
                candidate("com.bilibili", PlaybackState.STATE_PLAYING, true, true)), clock.get()));
        assertEquals(Arrays.asList("com.bilibili", "com.audiobook"),
                MediaSessionSelector.getRememberedPackages());
    }
}
