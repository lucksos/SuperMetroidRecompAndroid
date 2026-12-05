package com.snesrecomp.supermetroid;

import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import org.libsdl.app.SDLActivity;

/**
 * The game. SDL's activity runs libmain.so's SDL_main; the native host finds
 * the ROM that {@link RomImportActivity} stored in internal storage.
 *
 * Controllers (Bluetooth or USB) reach the host through SDL's game controller
 * API, using the pad mappings in config.ini. Without one, an on-screen pad
 * ({@link TouchControlsView}) is shown; it hides while a controller is in use
 * and comes back when the screen is touched.
 */
public class GameActivity extends SDLActivity implements InputManager.InputDeviceListener {
    private static final long EXIT_CONFIRM_MS = 2000;

    private long lastBackPress;
    private boolean lastBackFromController;
    private TouchControlsView touchControls;
    private InputManager inputManager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (mLayout == null) {
            return;  // SDL failed to load its libraries and shows its own error.
        }
        touchControls = new TouchControlsView(this);
        mLayout.addView(touchControls, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
        inputManager.registerInputDeviceListener(this, null);
        setTouchVisible(!controllerConnected());
    }

    @Override
    protected void onDestroy() {
        if (inputManager != null) {
            inputManager.unregisterInputDeviceListener(this);
        }
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        if (touchControls != null) {
            touchControls.releaseAll();
        }
        super.onPause();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        boolean fromController = isFromController(event.getDevice());
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            lastBackFromController = fromController;
        }
        if (fromController) {
            setTouchVisible(false);
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (isFromController(event.getDevice())) {
            setTouchVisible(false);
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        // A finger on the screen while the pad is hidden brings it back.
        if (touchControls != null && touchControls.getVisibility() != View.VISIBLE
                && event.getActionMasked() == MotionEvent.ACTION_DOWN
                && RomImportActivity.touchMode(this) == RomImportActivity.TOUCH_AUTO) {
            setTouchVisible(true);
            return true;
        }
        return super.dispatchTouchEvent(event);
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

    @Override
    public void onInputDeviceAdded(int deviceId) {
        if (isAttachedController(InputDevice.getDevice(deviceId))) {
            setTouchVisible(false);
        }
    }

    @Override
    public void onInputDeviceRemoved(int deviceId) {
        if (!controllerConnected()) {
            setTouchVisible(true);
        }
    }

    @Override
    public void onInputDeviceChanged(int deviceId) {
    }

    private void setTouchVisible(boolean visible) {
        if (touchControls == null) {
            return;
        }
        int mode = RomImportActivity.touchMode(this);
        if (mode == RomImportActivity.TOUCH_ALWAYS) {
            visible = true;
        } else if (mode == RomImportActivity.TOUCH_NEVER) {
            visible = false;
        }
        int want = visible ? View.VISIBLE : View.GONE;
        if (touchControls.getVisibility() == want) {
            return;
        }
        if (!visible) {
            touchControls.releaseAll();
        }
        touchControls.setVisibility(want);
    }

    private static boolean controllerConnected() {
        for (int id : InputDevice.getDeviceIds()) {
            if (isAttachedController(InputDevice.getDevice(id))) {
                return true;
            }
        }
        return false;
    }

    /**
     * A connected pad, for deciding whether to start with the touch pad
     * hidden. Some phones list built-in buttons as joysticks, so on Android
     * 10+ only external devices count; a built-in pad still hides the touch
     * pad as soon as it is used (dispatchKeyEvent).
     */
    private static boolean isAttachedController(InputDevice device) {
        if (!isFromController(device)) {
            return false;
        }
        return android.os.Build.VERSION.SDK_INT < 29 || device.isExternal();
    }

    private static boolean isFromController(InputDevice device) {
        if (device == null || device.isVirtual()) {
            return false;
        }
        int sources = device.getSources();
        return (sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }
}
