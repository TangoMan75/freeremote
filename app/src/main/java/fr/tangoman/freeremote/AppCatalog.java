package fr.tangoman.freeremote;

import java.util.ArrayList;
import java.util.List;

/**
 * App shortcuts offered by the Apps tab.
 *
 * <p>The Freebox Player exposes app-launch keys over HID. Android TV only
 * exposes app-link launch over the Remote v2 protocol; it has no installed-app
 * listing, so the entries below are common shortcuts that can be completed
 * with any app link from the Apps tab.</p>
 */
final class AppCatalog {

    private AppCatalog() {
    }

    static List<Entry> forType(Device.Type type) {
        List<Entry> entries = new ArrayList<>();
        if (type == Device.Type.FREEBOX_HID) {
            entries.add(Entry.hid(R.string.app_tv, "app_tv"));
            entries.add(Entry.hid(R.string.app_replay, "app_replay"));
            entries.add(Entry.hid(R.string.app_videoclub, "app_videoclub"));
            entries.add(Entry.hid(R.string.app_tv_guide, "app_guide"));
            entries.add(Entry.hid(R.string.app_tv_records, "app_records"));
            entries.add(Entry.hid(R.string.app_file_browser, "app_files"));
            entries.add(Entry.hid(R.string.app_youtube, "app_youtube"));
            entries.add(Entry.hid(R.string.app_radios, "app_radios"));
            entries.add(Entry.hid(R.string.app_canal_vod, "app_canal_vod"));
            entries.add(Entry.hid(R.string.app_pip, "app_pip"));
            entries.add(Entry.hid(R.string.app_netflix, "app_netflix"));
        } else if (type == Device.Type.ANDROID_TV) {
            entries.add(Entry.atv(R.string.app_youtube, "https://www.youtube.com/"));
            entries.add(Entry.atv(R.string.app_netflix, "https://www.netflix.com/"));
            entries.add(Entry.atv(R.string.app_prime_video, "https://www.primevideo.com/"));
            entries.add(Entry.atv(R.string.app_disney_plus, "https://www.disneyplus.com/"));
            entries.add(Entry.atv(R.string.app_spotify, "https://open.spotify.com/"));
            entries.add(Entry.atv(R.string.app_plex, "https://app.plex.tv/"));
            entries.add(Entry.atv(R.string.app_youtube_music, "https://music.youtube.com/"));
            entries.add(Entry.atv(R.string.app_google_play, "https://play.google.com/store"));
            entries.add(Entry.key(R.string.app_live_tv, 170));
            entries.add(Entry.key(R.string.app_tv_guide, 172));
            entries.add(Entry.key(R.string.app_recordings, 173));
            entries.add(Entry.key(R.string.app_settings, 176));
        }
        return entries;
    }

    static final class Entry {
        final int labelRes;
        final String appKey;
        final String appLink;
        final int keyCode;

        private Entry(int labelRes, String appKey, String appLink, int keyCode) {
            this.labelRes = labelRes;
            this.appKey = appKey;
            this.appLink = appLink;
            this.keyCode = keyCode;
        }

        static Entry hid(int labelRes, String appKey) {
            return new Entry(labelRes, appKey, null, 0);
        }

        static Entry atv(int labelRes, String appLink) {
            return new Entry(labelRes, null, appLink, 0);
        }

        static Entry key(int labelRes, int keyCode) {
            return new Entry(labelRes, null, null, keyCode);
        }

        boolean isAppKey() {
            return appKey != null;
        }

        boolean isAppLink() {
            return appLink != null;
        }
    }
}
