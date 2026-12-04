package fr.tangoman.freeremote;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Channel remembered by the TV guide favorite filter.
 *
 * <p>The stored values are the ones needed to find the channel again after the
 * TV guide is reloaded: its name, its number and the digits used to tune it.
 * Programme details are deliberately not stored, because they change over
 * time and the detail view is rebuilt from the fresh guide.</p>
 */
final class FavoriteChannel {

    final String name;
    final String number;
    final String digits;
    final String imageUrl;

    FavoriteChannel(String name, String number, String digits, String imageUrl) {
        this.name = name == null ? "" : name.trim();
        this.number = number == null ? "" : number.trim();
        this.digits = digits == null ? "" : digits.trim();
        this.imageUrl = imageUrl == null || imageUrl.isEmpty() ? null : imageUrl;
    }

    /**
     * Whether the given channel is the same channel as this favourite.
     *
     * <p>Delegates to {@link #equals(Object)} so the TV guide filter and the
     * add/remove button always agree on a channel's identity.</p>
     */
    boolean matches(String channelName, String channelNumber, String channelDigits) {
        return equals(new FavoriteChannel(channelName, channelNumber, channelDigits, null));
    }

    JSONObject toJson() throws JSONException {
        JSONObject object = new JSONObject();
        object.put("name", name);
        object.put("number", number);
        object.put("digits", digits);
        if (imageUrl != null) {
            object.put("image", imageUrl);
        }
        return object;
    }

    static FavoriteChannel fromJson(JSONObject object) {
        if (object == null) {
            return null;
        }
        String name = object.optString("name", "").trim();
        if (name.isEmpty()) {
            return null;
        }
        return new FavoriteChannel(
                name,
                object.optString("number", ""),
                object.optString("digits", ""),
                object.optString("image", ""));
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof FavoriteChannel)) {
            return false;
        }
        return identityKey().equals(((FavoriteChannel) other).identityKey());
    }

    @Override
    public int hashCode() {
        return identityKey().hashCode();
    }

    /**
     * One canonical identity for equality and hashing. The channel number and
     * name are preferred because they are stable when a stored favorite was
     * created before tuning digits were available; digits are the fallback.
     */
    private String identityKey() {
        String lowerName = name.toLowerCase(Locale.ROOT);
        if (!number.isEmpty()) {
            return "number:" + number + ":" + lowerName;
        }
        if (!digits.isEmpty()) {
            return "digits:" + digits;
        }
        return "name:" + lowerName;
    }
}
