package fr.tangoman.freeremote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public final class StatusTextTest {

    @Test
    public void channelsReportsMissingList() {
        assertEquals("No channel list available", StatusText.channels(0));
        assertEquals("No channel list available", StatusText.channels(-1));
    }

    @Test
    public void channelsUsesSingularForOne() {
        assertEquals("1 channel", StatusText.channels(1));
    }

    @Test
    public void channelsUsesPluralForMany() {
        assertEquals("42 channels", StatusText.channels(42));
    }

    @Test
    public void disconnectedKeepsReasonWithoutStatePrefix() {
        String detail = StatusText.disconnected("Connection lost");
        assertEquals("Connection lost", detail);
        assertFalse(detail.startsWith("Disconnected"));
    }

    @Test
    public void disconnectedFallsBackWhenReasonIsBlank() {
        // A HID timeout passes a null reason straight to RemoteScreen, which
        // hides its detail line; this fallback only covers listeners that do
        // display a reason string.
        assertEquals("Connection lost", StatusText.disconnected(null));
        assertEquals("Connection lost", StatusText.disconnected("  "));
    }

    @Test
    public void playerAndLoadingDetailsDoNotRepeatConnectionState() {
        assertEquals("Waiting for player", StatusText.waitingForPlayer());
        assertEquals("Loading channels…", StatusText.loadingChannels());
    }
}
