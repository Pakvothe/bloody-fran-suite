package ar.fran.bloody.mail;

/** On the main thread. {@code error} is null or a sentence in the phone's language. */
interface Done<T> {
    void done(T value, String error);
}
