package ar.fran.bloody.tvlauncher.app;

import android.view.KeyEvent;

/** Remote keycodes → FocusModel logical keys. Remotes vary a lot: several keys are accepted per action. */
final class InputRouter {
    private InputRouter() {}

    /** -1 if the key is not ours (media keys still go to the app that is playing). */
    static int map(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT: return FocusModel.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return FocusModel.RIGHT;
            case KeyEvent.KEYCODE_DPAD_UP: return FocusModel.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return FocusModel.DOWN;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A: return FocusModel.OK;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_BUTTON_B: return FocusModel.BACK;
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_BUTTON_Y: return FocusModel.MENU_KEY;
            default: return -1;
        }
    }
}
