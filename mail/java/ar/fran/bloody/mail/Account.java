package ar.fran.bloody.mail;

/** A mail account as the screens see it; the password is not here (see {@link Vault}). */
final class Account {
    /** Values of {@link #notice}. */
    static final int INSTANT = 0, MIN15 = 1, MIN30 = 2, OPEN = 3;

    long id;
    String address, name, imapHost, smtpHost;
    int imapPort, smtpPort, color, notice;
    /** It has Gmail's extensions; and, with {@link #allNotices}, notices for every category, not only primary. */
    boolean gmail, allNotices;
    /** What is wrong with it, as a sentence, or null. */
    String error;
}
