package nodomain.freeyourgadget.gadgetbridge.util;

import static org.junit.Assert.assertEquals;

import android.media.session.PlaybackState;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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

    @Test
    public void prefersPlayingWithTitleOverPausedIndexZero() {
        final List<MediaSessionSelector.SessionCandidate> candidates = Arrays.asList(
                candidate("com.paused.browser", PlaybackState.STATE_PAUSED, true),
                candidate("com.music.app", PlaybackState.STATE_PLAYING, true));
        assertEquals(1, MediaSessionSelector.selectBestIndex(candidates, null));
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
        assertEquals(1, MediaSessionSelector.selectBestIndex(candidates, null));
    }

    @Test
    public void emptyCandidateListReturnsMinusOne() {
        assertEquals(-1, MediaSessionSelector.selectBestIndex(new ArrayList<>(), null));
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
}
