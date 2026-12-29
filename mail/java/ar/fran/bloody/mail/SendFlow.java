package ar.fran.bloody.mail;

import java.io.IOException;

/**
 * The life of a message that is being sent. Every change is saved before acting on it, so that after the process dies
 * the saved state says what may already have happened.
 *
 * <pre>
 * STAGING (attachments being copied) -> WAITING -> CONNECTING -> DATA -> ACCEPTED -> gone
 * WAITING/CONNECTING: the server cannot have it, try again.    DATA cut or died -> UNSURE.
 * UNSURE: look for its Message-ID in Sent. Found -> ACCEPTED. Not found: where the server saves Sent by itself, keep
 * looking for some minutes, for Sent may lag; then, and elsewhere at once -> HELD. Not being there proves nothing, so
 * only the person can choose to send it again.
 * A 5xx -> FAILED. DRAFT: not being sent.
 * </pre>
 */
final class SendFlow {
    static final int DRAFT = 0, STAGING = 1, WAITING = 2, CONNECTING = 3, DATA = 4, UNSURE = 5, ACCEPTED = 6,
            FAILED = 7, HELD = 8;
    /** Returned by {@link #step} when the message is finished and its row can go. */
    static final int DONE = -1;
    /** The waits between looks, in seconds. */
    private static final int[] LOOKS = {60, 120, 300};

    static final class Item {
        long id, nextAt;
        int state, tries, looks;
        String messageId, error;
    }

    interface Journal {
        /** Must be on disk when it returns. */
        void save(Item item);
    }

    interface Post {
        /** Runs {@code beforeEnd} right before the point where the server may accept the message. */
        void deliver(Item item, Runnable beforeEnd) throws IOException;
    }

    interface SentBox {
        boolean has(Item item) throws IOException;

        void append(Item item) throws IOException;
    }

    private SendFlow() {}

    /** Waits grow from half a minute to an hour. */
    static long delay(int tries) {
        long[] seconds = {30, 60, 120, 300, 900, 1800, 3600};
        return seconds[Math.max(0, Math.min(tries, seconds.length) - 1)] * 1000;
    }

    /** What a state found on disk means after the process died in it. */
    static int recovered(int state) {
        return state == CONNECTING ? WAITING : state == DATA ? UNSURE : state;
    }

    static boolean due(Item it, long now) {
        return (it.state == WAITING || it.state == UNSURE || it.state == ACCEPTED) && it.nextAt <= now;
    }

    /**
     * Takes a due item as far as it can go now. {@code claim} must move WAITING to CONNECTING only if it is still
     * waiting, so that an undo and a send cannot both win. Gives the new state; a wrong password is thrown.
     */
    static int step(Item it, boolean serverSaves, long now, java.util.function.BooleanSupplier claim, Journal journal,
            Post post, SentBox sent) throws IOException {
        if (it.state == WAITING) {
            if (!claim.getAsBoolean()) return DRAFT;
            it.state = CONNECTING;
            journal.save(it);
            try {
                post.deliver(it, () -> {
                    it.state = DATA;
                    journal.save(it);
                });
                it.state = ACCEPTED;
                it.error = null;
                it.tries = 0;
                journal.save(it);
            } catch (Smtp.BadLogin e) {
                it.state = WAITING;
                journal.save(it);
                throw e;
            } catch (Smtp.Refused e) {
                // A reply, also after the dot: the server does not have it.
                it.error = e.getMessage();
                if (e.permanent()) {
                    it.state = FAILED;
                } else {
                    it.state = WAITING;
                    it.nextAt = now + delay(++it.tries);
                }
                journal.save(it);
                return it.state;
            } catch (IOException | RuntimeException e) {
                it.error = e.getClass().getSimpleName();
                // Accepted and not written down: also to be looked for in Sent, never sent again.
                if (it.state == DATA || it.state == ACCEPTED) {
                    it.state = UNSURE;
                    it.looks = 0;
                    it.nextAt = now + 20_000;
                } else {
                    it.state = WAITING;
                    it.nextAt = now + delay(++it.tries);
                }
                journal.save(it);
                return it.state;
            }
        }
        if (it.state == UNSURE) {
            boolean found;
            try {
                found = sent.has(it);
            } catch (Imap.BadLogin e) {
                throw e;
            } catch (Imap.Refused e) {
                if (e.permanent) {
                    it.state = HELD;
                    it.error = e.getMessage();
                } else {
                    it.nextAt = now + delay(++it.tries);
                }
                journal.save(it);
                return it.state;
            } catch (IOException e) {
                it.nextAt = now + delay(++it.tries);
                journal.save(it);
                return it.state;
            }
            if (found) {
                it.state = ACCEPTED;
                it.error = null;
                it.tries = 0;
            } else if (!serverSaves) {
                it.state = HELD;
            } else if (it.looks < LOOKS.length) {
                it.nextAt = now + LOOKS[it.looks++] * 1000L;
            } else {
                it.state = HELD;
            }
            journal.save(it);
            if (it.state != ACCEPTED) return it.state;
        }
        if (it.state == ACCEPTED) {
            if (serverSaves) return DONE;
            try {
                if (!sent.has(it)) sent.append(it);
                return DONE;
            } catch (IOException e) {
                // It was sent; only the copy is missing, and that is worth insisting on.
                it.error = e.getMessage();
                it.nextAt = now + delay(++it.tries);
                journal.save(it);
                return it.state;
            }
        }
        return it.state;
    }
}
