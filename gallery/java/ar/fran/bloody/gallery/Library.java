package ar.fran.bloody.gallery;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.TimeZone;

/** The photos and videos on the phone, newest first: one slot per item in primitive arrays. */
final class Library {
    static final int VIDEO = 1, FAVOURITE = 2, SCREENSHOT = 4;
    /** Only used on this side: a GIF is not edited. */
    static final int GIF = 8;

    static final class Album {
        long id;
        String name = "", path = "";
        boolean screenshots;
        int count, first;
    }

    final int size;
    final long[] id, time, album;
    final int[] duration, day;
    final byte[] flags;
    final HashMap<Long, Album> albums;
    /** File names, only read when a search needs them. */
    private String[] names;

    private Library(int size, HashMap<Long, Album> albums) {
        this.size = size;
        this.albums = albums;
        id = new long[size];
        time = new long[size];
        album = new long[size];
        duration = new int[size];
        day = new int[size];
        flags = new byte[size];
    }

    static Library empty() {
        return new Library(0, new HashMap<>());
    }

    boolean video(int i) {
        return (flags[i] & VIDEO) != 0;
    }

    Uri uri(int i) {
        return uri(id[i], video(i));
    }

    static Uri uri(long id, boolean video) {
        return ContentUris.withAppendedId(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
    }

    int indexOf(long wanted) {
        for (int i = 0; i < size; i++) if (id[i] == wanted) return i;
        return -1;
    }

    private static final Uri FILES = MediaStore.Files.getContentUri("external");
    private static final String MEDIA = "media_type IN (1,3) AND is_pending=0";

    private static Cursor query(ContentResolver r, String[] columns, boolean trash) {
        Bundle args = new Bundle();
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, trash ? "media_type IN (1,3)" : MEDIA);
        if (trash && Build.VERSION.SDK_INT >= 30) args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY);
        args.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "_id DESC");
        return r.query(FILES, columns, args, null);
    }

    static Library load(ContentResolver r, boolean trash) {
        boolean stars = Build.VERSION.SDK_INT >= 30;
        List<String> columns = new ArrayList<>(List.of("_id", "media_type", "datetaken", "date_modified", "bucket_id",
                "bucket_display_name", "relative_path", "duration", "mime_type"));
        if (stars) columns.add("is_favorite");
        HashMap<Long, Album> albums = new HashMap<>();
        try (Cursor c = query(r, columns.toArray(new String[0]), trash)) {
            if (c == null) return empty();
            Library all = new Library(c.getCount(), albums);
            int n = 0;
            while (n < all.size && c.moveToNext()) {
                all.id[n] = c.getLong(0);
                boolean video = c.getInt(1) == 3;
                long taken = c.getLong(2);
                all.time[n] = taken > 0 ? taken : c.getLong(3) * 1000;
                long bucket = c.getLong(4);
                all.album[n] = bucket;
                Album a = albums.get(bucket);
                if (a == null) {
                    a = new Album();
                    a.id = bucket;
                    a.name = c.getString(5) == null ? "/" : c.getString(5);
                    a.path = c.getString(6) == null ? "" : c.getString(6);
                    a.screenshots = (a.path + a.name).toLowerCase().contains("screenshot");
                    albums.put(bucket, a);
                }
                all.duration[n] = video ? (int) Math.min(c.getLong(7), Integer.MAX_VALUE) : 0;
                all.flags[n] = (byte) ((video ? VIDEO : 0) | (a.screenshots ? SCREENSHOT : 0)
                        | ("image/gif".equals(c.getString(8)) ? GIF : 0)
                        | (stars && c.getInt(9) != 0 ? FAVOURITE : 0));
                n++;
            }
            return all.sorted(n);
        } catch (SecurityException | IllegalArgumentException e) {
            return empty();
        }
    }

    private Library sorted(int n) {
        int[] order = Core.newestFirst(time, n);
        Library s = new Library(order.length, albums);
        TimeZone zone = TimeZone.getDefault();
        for (int i = 0; i < order.length; i++) {
            int k = order[i];
            s.id[i] = id[k];
            s.time[i] = time[k];
            s.album[i] = album[k];
            s.duration[i] = duration[k];
            s.flags[i] = flags[k];
            s.day[i] = (int) Math.floorDiv(time[k] + zone.getOffset(time[k]), 86_400_000L);
        }
        return s;
    }

    /** Albums in the order to show: the camera first, then by newest (0), name (1) or size (2). */
    Album[] albumList(int order) {
        List<Album> list = new ArrayList<>(albums.values());
        List<byte[]> names = new ArrayList<>();
        int bytes = 12 + size * 8;
        for (Album a : list) {
            byte[] name = cut(a.name);
            names.add(name);
            bytes += 10 + name.length;
        }
        ByteBuffer in = Core.buffer(bytes);
        in.putInt(order).putInt(size);
        for (int i = 0; i < size; i++) in.putLong(album[i]);
        in.putInt(list.size());
        for (int i = 0; i < list.size(); i++) {
            Album a = list.get(i);
            boolean camera = a.path.equalsIgnoreCase("DCIM/Camera/");
            in.putLong(a.id).put((byte) (camera ? 1 : 0)).put((byte) names.get(i).length).put(names.get(i));
        }
        ByteBuffer out = Core.albums(in.array(), list.size());
        if (out == null) return new Album[0];
        Album[] result = new Album[out.getInt()];
        for (int i = 0; i < result.length; i++) {
            Album a = albums.get(out.getLong());
            a.count = out.getInt();
            a.first = out.getInt();
            result[i] = a;
        }
        return result;
    }

    private static byte[] cut(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        return b.length <= 255 ? b : java.util.Arrays.copyOf(b, 255);
    }

    private synchronized String[] names(ContentResolver r, boolean trash) {
        if (names != null) return names;
        HashMap<Long, Integer> at = new HashMap<>(size * 2);
        for (int i = 0; i < size; i++) at.put(id[i], i);
        String[] found = new String[size];
        try (Cursor c = query(r, new String[] {"_id", "_display_name"}, trash)) {
            while (c != null && c.moveToNext()) {
                Integer i = at.get(c.getLong(0));
                if (i != null) found[i] = c.getString(1);
            }
        }
        return names = found;
    }

    /** Names are only worth their memory while searching. */
    synchronized void forgetNames() {
        names = null;
    }

    /** The items among {@code list} that pass the filter and, if there is one, the search. */
    int[] search(ContentResolver r, boolean trash, int[] list, int filter, String query) {
        boolean byName = !query.isEmpty();
        String[] file = byName ? names(r, trash) : null;
        byte[][] name = new byte[byName ? list.length : 0][];
        byte[] q = cut(query.length() > 60 ? query.substring(0, 60) : query);
        HashMap<Long, Integer> index = new HashMap<>();
        List<byte[]> albumNames = new ArrayList<>();
        int bytes = 16 + q.length + list.length * 8;
        for (Album a : albums.values()) {
            if (!byName || albumNames.size() >= 65535) break;
            index.put(a.id, albumNames.size());
            byte[] n = cut(a.name);
            albumNames.add(n);
            bytes += 1 + n.length;
        }
        for (int i = 0; i < name.length; i++) {
            name[i] = cut(file[list[i]] == null ? "" : file[list[i]]);
            bytes += name[i].length;
        }
        ByteBuffer in = Core.buffer(bytes);
        in.putInt(filter).putInt(q.length).put(q).putInt(albumNames.size());
        for (byte[] n : albumNames) in.put((byte) n.length).put(n);
        in.putInt(list.length);
        for (int i = 0; i < list.length; i++) {
            int item = list[i];
            Integer a = index.get(album[item]);
            in.putInt(day[item]).putShort((short) (a == null ? 65535 : a)).put(flags[item]);
            if (byName) in.put((byte) name[i].length).put(name[i]);
            else in.put((byte) 0);
        }
        int[] found = Core.search(in.array(), list.length);
        for (int i = 0; i < found.length; i++) found[i] = list[found[i]];
        return found;
    }
}
