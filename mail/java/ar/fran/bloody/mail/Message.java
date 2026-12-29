package ar.fran.bloody.mail;

import java.util.ArrayList;
import java.util.List;

final class Message {
    long id, account, thread;
    /** {@code from} is the address; to, cc and replyTo are "Name &lt;address&gt;" separated by commas. */
    String fromName, from, to, cc, replyTo, subject, snippet, messageId, references;
    long date;
    /** {@code mine}: sent by oneself, also from another address of the account. */
    boolean unread, starred, draft, mine;
    /** Attachments; those with a {@link Part#cid} may also be shown inside the HTML. */
    List<Part> files = new ArrayList<>();
    /** The text is saved; and it has an HTML form. */
    boolean bodyReady, html;
    /** The List-Unsubscribe header as it came, or null. */
    String unsubscribe;
}
