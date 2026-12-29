package ar.fran.bloody.music;

/** An album, artist, folder or book: its songs as positions in the library, in playing order. */
final class Group {
    final String key, name;
    final int[] songs;

    Group(String key, String name, int[] songs) {
        this.key = key;
        this.name = name;
        this.songs = songs;
    }
}
