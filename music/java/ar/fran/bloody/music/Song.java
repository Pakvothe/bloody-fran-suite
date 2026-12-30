package ar.fran.bloody.music;

import android.content.ContentUris;
import android.net.Uri;
import android.provider.MediaStore;

/** One audio file. */
final class Song {
    long id, albumId, size;
    int track, duration;
    /** Folder under the storage root, ending in {@code /}; on a card, with the card's name and {@code :} first. */
    String folder = "", file = "";
    String title = "", artist = "", album = "";
    /** A .m4b that the media store does not take for audio (Android 10): listed among the files. */
    boolean plainFile;
    /** Opened from another app: not in the library, not remembered. */
    Uri external;

    String path() {
        return folder + file;
    }

    boolean m4b() {
        return file.regionMatches(true, Math.max(0, file.length() - 4), ".m4b", 0, 4);
    }

    Uri uri() {
        if (external != null) return external;
        return ContentUris.withAppendedId(plainFile ? MediaStore.Files.getContentUri("external")
                : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
    }
}
