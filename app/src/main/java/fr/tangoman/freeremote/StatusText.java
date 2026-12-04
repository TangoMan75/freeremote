package fr.tangoman.freeremote;

import android.content.Context;

/**
 * Detail texts for the remote screen.
 *
 * <p>The connection bar owns the connected/disconnected state, so these
 * strings never repeat it.</p>
 */
final class StatusText {

    private StatusText() {
    }

    static String waitingForPlayer(Context context) {
        return context.getString(R.string.status_waiting_player);
    }

    static String loadingChannels(Context context) {
        return context.getString(R.string.status_loading_channels);
    }

    static String channels(Context context, int count) {
        if (count <= 0) {
            return context.getString(R.string.status_no_channel_list);
        }
        return count == 1
                ? context.getString(R.string.status_channels_one)
                : context.getString(R.string.status_channels_many, count);
    }

    static String disconnected(Context context, String reason) {
        if (reason == null || reason.trim().isEmpty()) {
            return context.getString(R.string.status_connection_lost);
        }
        return reason.trim();
    }

    // English helpers kept for unit tests that run without Android resources.
    static String waitingForPlayer() {
        return "Waiting for player";
    }

    static String loadingChannels() {
        return "Loading channels…";
    }

    static String channels(int count) {
        if (count <= 0) {
            return "No channel list available";
        }
        return count == 1 ? "1 channel" : count + " channels";
    }

    static String disconnected(String reason) {
        if (reason == null || reason.trim().isEmpty()) {
            return "Connection lost";
        }
        return reason.trim();
    }
}
