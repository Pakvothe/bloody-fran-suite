package ar.fran.bloody.music;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * The library as Android Auto browses it: Continue, Playlists, Albums, Artists, Books. A list is {@code kind:key}, a
 * song of it {@code kind:index:key}.
 */
final class Tree {
    private Tree() {}

    static final String ROOT = "root";
    /** A car shows only the start of a long list. */
    private static final int MOST = 500;

    static final class Item {
        final String id, title, subtitle;
        final boolean browsable;

        Item(String id, String title, String subtitle, boolean browsable) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.browsable = browsable;
        }
    }

    static List<Item> children(Context c, String parent) {
        List<Item> r = new ArrayList<>();
        Library l = Library.current;
        if (l == null) return r;
        switch (parent) {
            case ROOT:
                if (Player.get(c).song() != null) {
                    Song s = Player.get(c).song();
                    r.add(new Item("continue", c.getString(R.string.resume), s.title, false));
                }
                r.add(new Item("playlists", c.getString(R.string.playlists), "", true));
                r.add(new Item("albums", c.getString(R.string.albums), "", true));
                r.add(new Item("artists", c.getString(R.string.artists), "", true));
                r.add(new Item("books", c.getString(R.string.books), "", true));
                break;
            case "playlists":
                for (Store.Playlist p : Store.playlists(c)) r.add(new Item("pl:" + p.key(), p.name, "", true));
                break;
            case "albums":
                groups(r, "al:", l.albums, c.getString(R.string.unknown_album));
                break;
            case "artists":
                groups(r, "ar:", l.artists, c.getString(R.string.unknown_artist));
                break;
            case "books":
                for (Group g : l.books) r.add(new Item("bk:0:" + g.key, g.name, "", false));
                break;
            default:
                List<Song> songs = songs(c, parent);
                String kind = parent.substring(0, 3), key = parent.substring(3);
                for (int i = 0; i < songs.size() && i < MOST; i++) {
                    r.add(new Item(kind + i + ":" + key, songs.get(i).title, songs.get(i).artist, false));
                }
        }
        return r;
    }

    private static void groups(List<Item> into, String kind, Group[] groups, String unknown) {
        for (int i = 0; i < groups.length && i < MOST; i++) {
            Group g = groups[i];
            into.add(new Item(kind + g.key, g.name.isEmpty() ? unknown : g.name, "", true));
        }
    }

    /** The songs of {@code kind:key}. */
    private static List<Song> songs(Context c, String list) {
        Library l = Library.current;
        if (list.length() < 3) return new ArrayList<>();
        String key = list.substring(3);
        if (list.startsWith("pl:")) {
            List<Song> r = new ArrayList<>();
            Store.Playlist p = Store.playlist(c, key);
            if (p != null) {
                for (String path : p.paths) {
                    Song s = l.byPath(path);
                    if (s != null) r.add(s);
                }
            }
            return r;
        }
        Group g = Library.find(list.startsWith("al:") ? l.albums : list.startsWith("ar:") ? l.artists : l.books, key);
        return g == null ? new ArrayList<>() : l.songs(g.songs);
    }

    static void play(Context c, String id) {
        Library l = Library.current;
        Player p = Player.get(c);
        if (l == null) return;
        if (id.equals("continue")) {
            p.play();
            return;
        }
        int second = id.indexOf(':', 3);
        if (second < 0) return;
        String kind = id.substring(0, 3), key = id.substring(second + 1);
        if (kind.equals("bk:")) {
            Group g = Library.find(l.books, key);
            if (g != null) p.startBook(l, g);
            return;
        }
        List<Song> songs = songs(c, kind + key);
        int at;
        try {
            at = Integer.parseInt(id.substring(3, second));
        } catch (NumberFormatException e) {
            return;
        }
        if (at >= 0 && at < songs.size()) p.start(songs, at, p.shuffle, null, 0);
    }

    /** "Play something": everything that matches, or all the music when nothing was said. */
    static void search(Context c, String query) {
        Library l = Library.current;
        if (l == null) return;
        Player p = Player.get(c);
        if (query == null || query.trim().isEmpty()) {
            if (p.song() != null) p.play();
            else p.start(l.songs(l.byTitle), -1, true, null, 0);
            return;
        }
        Search s = new Search(l);
        int[] found = s.songs(query);
        if (found.length > 0) p.start(l.songs(found), 0, false, null, 0);
    }
}
