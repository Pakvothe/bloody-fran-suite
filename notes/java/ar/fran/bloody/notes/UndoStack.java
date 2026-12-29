package ar.fran.bloody.notes;

import java.util.ArrayDeque;

/** Undo and redo for one note, keeping only the piece each step changed. */
final class UndoStack {
    private static final int KEEP = 200;

    private static final class Step {
        int at, kindBefore, kindAfter;
        String removed, added;
    }

    private final ArrayDeque<Step> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    String body;
    int kind;

    UndoStack(String body, int kind) {
        this.body = body;
        this.kind = kind;
    }

    void record(String next, int nextKind) {
        if (next.equals(body) && nextKind == kind) return;
        int max = Math.min(body.length(), next.length()), head = 0, tail = 0;
        while (head < max && body.charAt(head) == next.charAt(head)) head++;
        while (tail < max - head && body.charAt(body.length() - 1 - tail) == next.charAt(next.length() - 1 - tail)) tail++;
        Step s = new Step();
        s.at = head;
        s.removed = body.substring(head, body.length() - tail);
        s.added = next.substring(head, next.length() - tail);
        s.kindBefore = kind;
        s.kindAfter = nextKind;
        undo.push(s);
        if (undo.size() > KEEP) undo.removeLast();
        redo.clear();
        body = next;
        kind = nextKind;
    }

    boolean canUndo() { return !undo.isEmpty(); }

    boolean canRedo() { return !redo.isEmpty(); }

    /** Returns where the cursor belongs afterwards, or -1 if there was nothing to undo. */
    int undo() {
        Step s = undo.poll();
        if (s == null) return -1;
        body = body.substring(0, s.at) + s.removed + body.substring(s.at + s.added.length());
        kind = s.kindBefore;
        redo.push(s);
        return s.at + s.removed.length();
    }

    int redo() {
        Step s = redo.poll();
        if (s == null) return -1;
        body = body.substring(0, s.at) + s.added + body.substring(s.at + s.removed.length());
        kind = s.kindAfter;
        undo.push(s);
        return s.at + s.added.length();
    }
}
