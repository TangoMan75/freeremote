package fr.tangoman.freeremote;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persists the favourite channels for each selected device.
 *
 * <p>Favourites are stored per device identity, so a Freebox and an Android TV
 * can keep independent lists. The payload is kept in the encrypted preference
 * store used by the rest of the app.</p>
 */
final class FavoritesStore {

    private final SecurePrefs preferences;

    FavoritesStore(SecurePrefs preferences) {
        this.preferences = preferences;
    }

    List<FavoriteChannel> load(Device device) {
        List<FavoriteChannel> favorites = new ArrayList<>();
        if (device == null) {
            return favorites;
        }
        String raw = preferences.getString(key(device), "");
        if (raw.isEmpty()) {
            return favorites;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                FavoriteChannel channel =
                        FavoriteChannel.fromJson(array.optJSONObject(i));
                if (channel != null) {
                    favorites.add(channel);
                }
            }
        } catch (Exception ignored) {
            // A corrupt value is treated as an empty list.
        }
        return favorites;
    }

    /**
     * Adds the channel when it is not a favourite and removes it otherwise.
     *
     * @return {@code true} when the channel is now a favourite.
     */
    boolean toggle(Device device, FavoriteChannel channel) {
        if (device == null || channel == null) {
            return false;
        }
        List<FavoriteChannel> favorites = load(device);
        boolean removed = favorites.remove(channel);
        if (!removed) {
            favorites.add(0, channel);
        }
        save(device, favorites);
        return !removed;
    }

    private void save(Device device, List<FavoriteChannel> favorites) {
        JSONArray array = new JSONArray();
        for (FavoriteChannel favorite : favorites) {
            try {
                array.put(favorite.toJson());
            } catch (Exception ignored) {
                // Skip an entry that cannot be serialized.
            }
        }
        preferences.putString(key(device), array.toString());
    }

    private static String key(Device device) {
        String host = device.host == null ? "" : device.host;
        host = host.replace(':', '_').replace('/', '_');
        return "favorite_channels_"
                + device.type.name().toLowerCase(Locale.ROOT)
                + "_" + host + "_" + device.port;
    }
}
