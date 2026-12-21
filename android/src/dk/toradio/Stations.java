package dk.toradio;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Built-in channels, channels the user added, and which ones are favourites. */
final class Stations {
    static final class Station {
        final String name, url;
        final boolean custom;
        Station(String name, String url, boolean custom) {
            this.name = name; this.url = url; this.custom = custom;
        }
    }

    private static final String OLD = "https://drliveradio1.akamaized.net/hls/live/2097651/";
    private static final String HLS = "https://drliveradio2.akamaized.net/hls/live/2118698/";
    private static final String MP3 = "https://live-icy.dr.dk/A/";
    /** Channels starred for the user once, when a version introduces them. */
    private static final String[][] NEW = {{"addedNibenitten", "nibenitten"}, {"addedLimfjord", "limfjordslager"}};
    /** Name, key, then addresses to try, best first. Favourites save the key, so addresses can change. */
    private static final String[][] PRESETS = {
        {"DR P1", "dr:p1", MP3 + "A03H.mp3", HLS + "p1/masterab.m3u8"},
        {"DR P2", "dr:p2", MP3 + "A04H.mp3", HLS + "p2/masterab.m3u8"},
        {"DR P3", "dr:p3", MP3 + "A05H.mp3", HLS + "p3/masterab.m3u8"},
        {"DR P4 København", "dr:p4kobenhavn", MP3 + "A08H.mp3", HLS + "p4kobenhavn/masterab.m3u8"},
        {"DR P4 Nordjylland", "dr:p4nordjylland", MP3 + "A10H.mp3", HLS + "p4nordjylland/masterab.m3u8"},
        {"DR P6 Beat", "dr:p6beat", MP3 + "A29H.mp3", HLS + "p6beat/masterab.m3u8"},
        // The station has no https stream, which is why the manifest allows unencrypted traffic.
        {"Radio Nibenitten", "nibenitten", "http://stream.nibenitten.dk/netradio"},
        {"Limfjord Slager", "limfjordslager", "https://media.limfjordnetradio.dk/plusslager128"}};

    static String[] sources(String url) {
        for (String[] s : PRESETS) if (url.equals(s[1])) return Arrays.copyOfRange(s, 2, s.length);
        return new String[] {url};
    }

    /** Versions 1.0 and 1.1 saved DR's full, now dead, address. */
    private static String upgrade(String url) {
        for (String[] s : PRESETS)
            if (s[1].startsWith("dr:") && url.equals(OLD + s[1].substring(3) + "/masterab.m3u8")) return s[1];
        return url;
    }

    private final SharedPreferences prefs;

    Stations(Context c) { this(c.getSharedPreferences("stations", Context.MODE_PRIVATE)); }

    Stations(SharedPreferences p) {
        prefs = p;
        if (!p.contains("favourites")) { // first start, or updated from 1.0 which had two fixed channels
            List<String> favs = new ArrayList<String>();
            for (int i = 0; i < 2; i++) {
                String[] d = PRESETS[i == 0 ? 0 : 2];
                String url = upgrade(p.getString("url" + i, d[1]));
                if (find(url) == null) add(p.getString("name" + i, d[0]), url);
                if (!favs.contains(url)) favs.add(url);
            }
            put("favourites", favs);
        } else {
            List<String> favs = new ArrayList<String>();
            for (String url : get("favourites")) favs.add(upgrade(url));
            put("favourites", favs);
        }
        for (String[] n : NEW) if (!p.contains(n[0])) { // once only, so removing the star sticks
            if (!isFavourite(n[1])) toggleFavourite(n[1]);
            p.edit().putString(n[0], "yes").apply();
        }
    }

    List<Station> all() {
        List<Station> out = new ArrayList<Station>();
        for (String[] s : PRESETS) out.add(new Station(s[0], s[1], false));
        for (String line : get("custom")) {
            int tab = line.indexOf('\t');
            out.add(new Station(line.substring(0, tab), line.substring(tab + 1), true));
        }
        return out;
    }

    /** In the order they were starred. */
    List<Station> favourites() {
        List<Station> out = new ArrayList<Station>();
        for (String url : get("favourites")) {
            Station s = find(url);
            if (s != null) out.add(s);
        }
        return out;
    }

    Station find(String url) {
        for (Station s : all()) if (s.url.equals(url)) return s;
        return null;
    }

    /** What the play button starts when nothing is on: the latest channel, else the first favourite. */
    Station last() {
        Station s = find(prefs.getString("last", ""));
        if (s != null) return s;
        List<Station> f = favourites();
        return f.isEmpty() ? all().get(0) : f.get(0);
    }

    void setLast(String url) { prefs.edit().putString("last", url).apply(); }

    boolean isFavourite(String url) { return get("favourites").contains(url); }

    void toggleFavourite(String url) {
        List<String> favs = get("favourites");
        if (!favs.remove(url)) favs.add(url);
        put("favourites", favs);
    }

    /** Returns false if the address is already in the list. */
    boolean add(String name, String url) {
        url = url.replaceAll("\\s", "");
        if (find(url) != null) return false;
        List<String> custom = get("custom");
        custom.add(name.replaceAll("\\s+", " ").trim() + "\t" + url);
        put("custom", custom);
        return true;
    }

    void remove(String url) {
        List<String> custom = get("custom"), keep = new ArrayList<String>();
        for (String line : custom) if (!line.endsWith("\t" + url)) keep.add(line);
        put("custom", keep);
        if (isFavourite(url)) toggleFavourite(url);
    }

    /** The channel before or after this one among the favourites; null if there is no other. */
    Station step(String url, int by) {
        List<Station> f = favourites();
        if (f.isEmpty()) return null;
        int at = -1;
        for (int i = 0; i < f.size(); i++) if (f.get(i).url.equals(url)) at = i;
        if (at < 0) return f.get(by > 0 ? 0 : f.size() - 1);
        return f.size() == 1 ? null : f.get((at + by + f.size()) % f.size());
    }

    private List<String> get(String key) {
        List<String> out = new ArrayList<String>();
        for (String s : prefs.getString(key, "").split("\n")) if (!s.isEmpty()) out.add(s);
        return out;
    }
    private void put(String key, List<String> lines) {
        StringBuilder b = new StringBuilder();
        for (String s : lines) b.append(s).append('\n');
        prefs.edit().putString(key, b.toString()).apply();
    }
}
