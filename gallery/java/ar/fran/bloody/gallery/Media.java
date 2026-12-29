package ar.fran.bloody.gallery;

import android.net.Uri;
import android.provider.MediaStore;

/** One photo or video, built only for what is on the screen. */
final class Media {
    final Uri uri;
    final boolean video;
    /** It lives in MediaStore, so it can be changed. */
    final boolean owned;
    boolean favourite, trashed, gif;
    long time;

    Media(Uri uri, boolean video, boolean owned) {
        this.uri = uri;
        this.video = video;
        this.owned = owned;
    }

    static Media of(Library library, int index) {
        Media m = new Media(library.uri(index), library.video(index), true);
        m.favourite = (library.flags[index] & Library.FAVOURITE) != 0;
        m.gif = (library.flags[index] & Library.GIF) != 0;
        m.time = library.time[index];
        return m;
    }

    /** True for an item of MediaStore, which the gallery can change. */
    static boolean inMediaStore(Uri uri) {
        String path = uri.getPath();
        return MediaStore.AUTHORITY.equals(uri.getAuthority()) && path != null
                && (path.contains("/images/") || path.contains("/video/") || path.contains("/file/"));
    }
}
