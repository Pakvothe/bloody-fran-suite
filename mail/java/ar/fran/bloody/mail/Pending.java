package ar.fran.bloody.mail;

/** A message in the outbox: {@code state} is one of {@link SendFlow}'s. */
final class Pending {
    long id, account;
    String to, subject, error;
    int state;
}
