package ar.fran.bloody.mail;

/** A label (Gmail) or folder. {@code id} goes in "label:&lt;id&gt;" and in {@link Mail#act}. */
final class Label {
    String id, name;
    boolean system;
}
