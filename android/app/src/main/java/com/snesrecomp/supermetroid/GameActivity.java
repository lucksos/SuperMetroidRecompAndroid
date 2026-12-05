package com.snesrecomp.supermetroid;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.Toast;

import org.libsdl.app.SDLActivity;

/**
 * The game. SDL's activity runs libmain.so's SDL_main; the native host finds
 * the ROM that {@link RomImportActivity} stored in internal storage.
 *
 * Controllers (Bluetooth or USB) reach the host through SDL's game controller
 * API, using the pad mappings in config.ini.
 */
public class GameActivity extends SDLActivity {
    private static final long EXIT_CONFIRM_MS = 2000;

    private long lastBackPress;
    private boolean lastBackFromController;

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            lastBackFromController = isFromController(event);
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        // SDL routes a recognised pad's back/select button to the controller
        // API and never gets here. A pad SDL does not recognise sends it down
        // the keyboard path, and SDL then calls this as the system back key:
        // a button on a controller is game input, never "leave the game".
        if (lastBackFromController) {
            lastBackFromController = false;
            return;
        }
        // The phone's own back key: ask for a second press, so a stray tap does
        // not end the session. The host writes the battery save when it exits.
        long now = SystemClock.elapsedRealtime();
        if (now - lastBackPress < EXIT_CONFIRM_MS) {
            super.onBackPressed();
            return;
        }
        lastBackPress = now;
        Toast.makeText(this, R.string.back_to_exit, Toast.LENGTH_SHORT).show();
    }

    private static boolean isFromController(KeyEvent event) {
        InputDevice device = event.getDevice();
        if (device == null || device.isVirtual()) {
            return false;
        }
        int sources = device.getSources();
        return (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }
}
