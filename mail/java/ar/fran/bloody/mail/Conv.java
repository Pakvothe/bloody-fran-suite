package ar.fran.bloody.mail;

/** A conversation as one row of a list. */
final class Conv {
    long account, id;
    String who, subject, snippet;
    long date;
    int count;
    /** {@code answered}: the last word is one's own, and {@code snippet} is its start. */
    boolean unread, starred, files, answered;
    /** The list it was read from, which is where actions on it apply. Set by the engine. */
    String box;
}
