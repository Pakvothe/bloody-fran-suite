package ar.fran.bloody.mail;

/** The text of a message. HTML comes already cleaned; {@code remote}: it has images that would be fetched. */
final class Body {
    boolean html;
    String text;
    boolean remote;
}
