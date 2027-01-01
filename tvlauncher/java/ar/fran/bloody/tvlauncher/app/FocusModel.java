package ar.fran.bloody.tvlauncher.app;

import java.nio.ByteBuffer;
import java.util.Arrays;

import ar.fran.bloody.tvlauncher.data.Core;

/**
 * Where the focus is. What each key does is decided by the Blood core (op FOCUS): this keeps its state between one
 * event and the next, and hands the answer to the Stage. If the core fails, the shelf and the panels still work.
 */
public final class FocusModel {
    // Modes.
    public static final int SHELF = 0, MOVING = 1, MENU = 2, PANEL_LIST = 3, PANEL_INDEX = 4, PANEL_ROWS = 5, AMBIENT = 6,
        NOW_PLAYING = 7;
    // Keys.
    public static final int LEFT = 0, RIGHT = 1, UP = 2, DOWN = 3, OK = 4, LONG_OK = 5, BACK = 6, MENU_KEY = 7, HOME = 8;
    // What the screen has to do.
    public static final int NONE = 0, FOCUS = 1, LAUNCH = 2, OPEN_ALL = 3, OPEN_INPUTS = 4, OPEN_SETTINGS = 5,
        CLOSE_PANEL = 6, LIST_FOCUS = 7, LIST_LAUNCH = 8, INDEX_ENTER = 9, INDEX_FOCUS = 10, INDEX_EXIT = 11,
        OPEN_MENU = 12, MENU_FOCUS = 13, MENU_PICK = 14, CLOSE_MENU = 15, MOVE_STEP = 16, MOVE_DROP = 17,
        ROW_FOCUS = 18, ROW_PICK = 19, WAKE = 20, WAKE_HOME = 21,
        NP_FOCUS = 22, NP_TOGGLE = 23, NP_LEAVE = 24;
    /** The round buttons at the end of the shelf. */
    public static final int BUTTON_ALL = 0, BUTTON_INPUTS = 1, BUTTON_SETTINGS = 2;

    // Events of the core.
    private static final int E_KEY = 0, E_SHELF = 1, E_SHELF_FOCUS = 2, E_LIST = 3, E_LIST_OPEN = 4, E_ROWS_OPEN = 5,
        E_PLAYING = 6, E_ROW_FOCUS = 7, E_ROWS = 8, E_CLOSE = 9, E_MENU_OPEN = 10, E_MENU_CLOSE = 11, E_AMBIENT = 12, E_MOVE = 13;
    // Places in the state.
    private static final int MODE = 0, INDEX = 1, LIST = 2, LETTER = 3, MENU_AT = 4, ROW = 7, ROW_COUNT = 8, FAVORITES = 10, INPUTS = 11,
        STATE = 24;

    private byte[] in = new byte[STATE + 7];
    private final byte[] out = new byte[1 + STATE];
    private final ByteBuffer answer = Core.little(out);

    private int get(int k) {
        return answer.getShort(1 + 2 * k);
    }

    private int send(int event, int arg) {
        System.arraycopy(out, 1, in, 0, STATE);
        in[STATE] = (byte) event;
        for (int k = 0; k < 4; k++) in[STATE + 1 + k] = (byte) (arg >> 8 * k);
        return Core.focus(in, out) ? out[0] : plain(event, arg);
    }

    public int state() {
        return get(MODE);
    }

    public int index() {
        return get(INDEX);
    }

    public int listIndex() {
        return get(LIST);
    }

    public int letterIndex() {
        return get(LETTER);
    }

    public int menuIndex() {
        return get(MENU_AT);
    }

    public int rowIndex() {
        return get(ROW);
    }

    /** The favorite with the focus, or -1 if it is on a button. */
    public int focusedFavorite() {
        return index() < get(FAVORITES) ? index() : -1;
    }

    public void setShelf(int favorites, boolean hasInputs) {
        send(E_SHELF, favorites | (hasInputs ? 1 << 16 : 0));
    }

    public void focusShelf(int i) {
        send(E_SHELF_FOCUS, Math.max(0, i));
    }

    /** The letter (0 to 26) of each app in the list. */
    public void setList(byte[] letters) {
        in = Arrays.copyOf(in, STATE + 7 + letters.length);
        in[STATE + 5] = (byte) letters.length;
        in[STATE + 6] = (byte) (letters.length >> 8);
        System.arraycopy(letters, 0, in, STATE + 7, letters.length);
        send(E_LIST, 0);
    }

    public void openList() {
        send(E_LIST_OPEN, 0);
    }

    /** A panel of rows (inputs, settings or a text) opens with the focus on the first one. */
    public void openRows(int count) {
        send(E_ROWS_OPEN, count);
    }

    public void focusRow(int i) {
        send(E_ROW_FOCUS, i);
    }

    public void setRowCount(int count) {
        send(E_ROWS, count);
    }

    public void closePanel() {
        send(E_CLOSE, 0);
    }

    /** True if what played had the focus and it had to go back to the shelf. */
    public boolean setNowPlaying(boolean visible) {
        return send(E_PLAYING, visible ? 1 : 0) == 1;
    }

    /** The Stage decides what the choices are. */
    public void openMenu(int size) {
        send(E_MENU_OPEN, size);
    }

    public void closeMenu() {
        send(E_MENU_CLOSE, 0);
    }

    /** Only from the plain shelf: not with a panel or a menu, nor while moving a favorite. */
    public boolean enterAmbient() {
        return send(E_AMBIENT, 0) == 1;
    }

    public void startMoving() {
        send(E_MOVE, 0);
    }

    public int onKey(int key) {
        return send(E_KEY, key);
    }

    // --- Without the core: open a favorite, the settings, or an input ---

    private void put(int k, int v) {
        answer.putShort(1 + 2 * k, (short) v);
    }

    private int plain(int event, int arg) {
        int size = get(FAVORITES) + (get(INPUTS) != 0 ? 3 : 2), at = index();
        switch (event) {
            case E_SHELF:
                put(FAVORITES, arg & 0xFFFF);
                put(INPUTS, arg >> 16);
                put(INDEX, 0);
                return 0;
            case E_SHELF_FOCUS:
                put(INDEX, Math.min(arg, size - 1));
                return 0;
            case E_ROWS_OPEN:
                put(MODE, PANEL_ROWS);
                put(ROW_COUNT, arg);
                put(ROW, 0);
                return 0;
            case E_LIST_OPEN:
                put(MODE, PANEL_LIST);
                put(LIST, 0);
                return 0;
            case E_CLOSE:
                put(MODE, SHELF);
                return 0;
            case E_KEY:
                break;
            default:
                return 0;
        }
        int mode = state();
        if (mode == SHELF) {
            if (arg == LEFT && at > 0 || arg == RIGHT && at < size - 1) {
                put(INDEX, at + (arg == LEFT ? -1 : 1));
                return FOCUS;
            }
            if (arg != OK) return NONE;
            int b = at - get(FAVORITES);
            return b < 0 ? LAUNCH : b == 0 ? OPEN_ALL : b == 1 && get(INPUTS) != 0 ? OPEN_INPUTS : OPEN_SETTINGS;
        }
        if (arg == BACK || arg == HOME || arg == LEFT || mode != PANEL_LIST && mode != PANEL_ROWS) {
            put(MODE, SHELF);
            return CLOSE_PANEL;
        }
        boolean list = mode == PANEL_LIST;
        int k = list ? LIST : ROW, n = list ? in.length - STATE - 7 : get(ROW_COUNT);
        if (arg == UP && get(k) > 0 || arg == DOWN && get(k) < n - 1) {
            put(k, get(k) + (arg == UP ? -1 : 1));
            return list ? LIST_FOCUS : ROW_FOCUS;
        }
        return arg == OK && n > 0 ? list ? LIST_LAUNCH : ROW_PICK : NONE;
    }
}
