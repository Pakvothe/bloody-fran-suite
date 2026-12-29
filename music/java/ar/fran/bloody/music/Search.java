package ar.fran.bloody.music;

/** The texts of a library ready for the core to search: built once, asked on every letter typed. */
final class Search {
    private final Library library;
    private byte[] texts;

    Search(Library library) {
        this.library = library;
    }

    Library library() {
        return library;
    }

    private void build() {
        if (texts != null) return;
        Core.In in = new Core.In();
        for (int i : library.byTitle) {
            Song s = library.songs[i];
            in.text(s.title + " " + s.artist + " " + s.album);
        }
        texts = in.done();
    }

    /** Positions in the library of the songs holding every word. */
    int[] songs(String query) {
        build();
        int[] found = Core.search(query, texts, library.byTitle.length);
        for (int i = 0; i < found.length; i++) found[i] = library.byTitle[found[i]];
        return found;
    }

    /** Positions among {@code names} of those holding every word. */
    static int[] names(String query, String[] names) {
        Core.In in = new Core.In();
        for (String n : names) in.text(n);
        return Core.search(query, in.done(), names.length);
    }
}
