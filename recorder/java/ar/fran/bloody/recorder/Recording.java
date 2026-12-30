package ar.fran.bloody.recorder;

final class Recording {
    long id, duration, size, added;
    String name, extension;
    /** The second line of its row, built once when the list is read. */
    String detail;
}
