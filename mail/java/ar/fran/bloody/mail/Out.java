package ar.fran.bloody.mail;

import android.net.Uri;
import java.util.ArrayList;
import java.util.List;

/** A message being written. {@code id} 0 until it is first saved; {@code replyTo} is a {@link Message#id}. */
final class Out {
    long id, account;
    String to = "", cc = "", bcc = "", subject = "", body = "";
    long replyTo;
    boolean forward;
    List<Uri> files = new ArrayList<>();
}
