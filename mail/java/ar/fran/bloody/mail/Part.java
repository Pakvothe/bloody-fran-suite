package ar.fran.bloody.mail;

/** One attachment. {@code size} is about what the file weighs once decoded. */
final class Part {
    long id, message;
    String name, mime;
    long size;
    String cid;
}
