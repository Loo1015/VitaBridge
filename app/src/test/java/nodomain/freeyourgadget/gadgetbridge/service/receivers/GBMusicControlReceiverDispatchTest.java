package nodomain.freeyourgadget.gadgetbridge.service.receivers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;

import org.junit.Test;
import org.robolectric.annotation.Config;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

@Config(sdk = 28)
public class GBMusicControlReceiverDispatchTest extends TestBase {

    @Test
    public void declaresMatchingActionOnModernSdkDispatchesViaMediaButton() {
        // QQ Music reports actions=1911, which includes ACTION_PLAY/ACTION_PAUSE.
        final long qqMusicActions = 1911L;
        final PlaybackState state = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1.0f)
                .setActions(qqMusicActions)
                .build();
        assertTrue(GBMusicControlReceiver.shouldDispatchViaMediaButton(
                Build.VERSION_CODES.O, 0L, state, PlaybackState.ACTION_PLAY));
    }

    @Test
    public void nullPlaybackStateNeverDispatchesViaMediaButton() {
        assertFalse(GBMusicControlReceiver.shouldDispatchViaMediaButton(
                Build.VERSION_CODES.O, 0L, null, PlaybackState.ACTION_PLAY));
    }

    @Test
    public void missingActionBitNeverDispatchesViaMediaButton() {
        final PlaybackState state = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1.0f)
                .setActions(PlaybackState.ACTION_STOP)
                .build();
        assertFalse(GBMusicControlReceiver.shouldDispatchViaMediaButton(
                Build.VERSION_CODES.O, 0L, state, PlaybackState.ACTION_PLAY));
    }

    @Test
    public void preORequiresHandlesMediaButtonsFlag() {
        final PlaybackState state = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1.0f)
                .setActions(PlaybackState.ACTION_PLAY)
                .build();
        assertFalse(GBMusicControlReceiver.shouldDispatchViaMediaButton(
                Build.VERSION_CODES.N, 0L, state, PlaybackState.ACTION_PLAY));
        assertTrue(GBMusicControlReceiver.shouldDispatchViaMediaButton(
                Build.VERSION_CODES.N, MediaSession.FLAG_HANDLES_MEDIA_BUTTONS,
                state, PlaybackState.ACTION_PLAY));
    }

    @Test
    public void playPauseDuringBufferingResolvesToPause() {
        final PlaybackState buffering = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_BUFFERING, 0, 1.0f)
                .build();
        assertEquals(GBDeviceEventMusicControl.Event.PAUSE,
                GBMusicControlReceiver.resolvePlayPauseCommand(buffering));
    }

    @Test
    public void playPauseDuringPlayingResolvesToPauseAndOtherStatesToPlay() {
        final PlaybackState playing = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1.0f)
                .build();
        final PlaybackState paused = new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PAUSED, 0, 1.0f)
                .build();
        assertEquals(GBDeviceEventMusicControl.Event.PAUSE,
                GBMusicControlReceiver.resolvePlayPauseCommand(playing));
        assertEquals(GBDeviceEventMusicControl.Event.PLAY,
                GBMusicControlReceiver.resolvePlayPauseCommand(paused));
        assertEquals(GBDeviceEventMusicControl.Event.PLAY,
                GBMusicControlReceiver.resolvePlayPauseCommand(null));
    }
}
