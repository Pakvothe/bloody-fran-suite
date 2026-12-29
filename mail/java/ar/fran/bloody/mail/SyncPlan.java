package ar.fran.bloody.mail;

/** What has to be asked after a SELECT, comparing it with what was saved the last time. */
final class SyncPlan {
    /** What was saved: all zero for a mailbox never synced. */
    static final class State {
        long uidvalidity, uidnext, modseq, total;
    }

    final boolean reset, first, fetchNew, fetchFlags;

    private SyncPlan(boolean reset, boolean first, boolean fetchNew, boolean fetchFlags) {
        this.reset = reset;
        this.first = first;
        this.fetchNew = fetchNew;
        this.fetchFlags = fetchFlags;
    }

    static SyncPlan of(State saved, Imap.Selected now) {
        boolean reset = saved.uidvalidity != 0 && saved.uidvalidity != now.uidvalidity;
        // Never synced: there may already be rows that a search found, with their UIDVALIDITY.
        boolean first = saved.uidnext == 0 || reset;
        if (first) return new SyncPlan(reset, true, false, false);
        // Servers without UIDNEXT in SELECT: only the count can tell.
        boolean news = now.uidnext > 0 ? now.uidnext > saved.uidnext : now.exists != saved.total || now.modseq == 0;
        boolean flags = now.modseq == 0 || now.modseq != saved.modseq;
        return new SyncPlan(false, false, news, flags);
    }

    /** Whether something left the mailbox: the count is not the old one plus what arrived. */
    static boolean gone(State saved, Imap.Selected now, int arrived) {
        return now.exists != saved.total + arrived;
    }
}
