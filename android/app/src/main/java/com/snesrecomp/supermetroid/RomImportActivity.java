package com.snesrecomp.supermetroid;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.IOException;

/**
 * Launcher entry: the home screen. Without a stored ROM it asks for the
 * player's own copy through the system file picker (Storage Access Framework,
 * so no storage permission is needed). With one it offers Play (focused, so a
 * controller's A starts the game), Mods, the on-screen controls mode and
 * Change ROM.
 */
public class RomImportActivity extends Activity {
    /** Set by the "Change ROM" launcher shortcut (res/xml/shortcuts.xml). */
    static final String EXTRA_FORCE_PICKER = "com.snesrecomp.supermetroid.FORCE_PICKER";

    static final String PREFS = "settings";
    static final String PREF_TOUCH_MODE = "touch_mode";
    static final int TOUCH_AUTO = 0, TOUCH_ALWAYS = 1, TOUCH_NEVER = 2;

    private static final int REQUEST_PICK_ROM = 1;

    private TextView status;
    private Button pick, play, mods, touch;
    private ProgressBar progress;

    static int touchMode(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_TOUCH_MODE, TOUCH_AUTO);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_rom_import);
        status = findViewById(R.id.rom_status);
        pick = findViewById(R.id.rom_pick);
        play = findViewById(R.id.home_play);
        mods = findViewById(R.id.home_mods);
        touch = findViewById(R.id.home_touch);
        progress = findViewById(R.id.rom_progress);
        pick.setOnClickListener(v -> openPicker());
        play.setOnClickListener(v -> startGame());
        mods.setOnClickListener(v -> startActivity(new Intent(this, ModsActivity.class)));
        touch.setOnClickListener(v -> {
            SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            prefs.edit().putInt(PREF_TOUCH_MODE, (touchMode(this) + 1) % 3).apply();
            updateTouchLabel();
        });

        // Launcher shortcuts deliver XML extras as strings.
        Bundle extras = getIntent().getExtras();
        boolean force = extras != null
            && "true".equals(String.valueOf(extras.get(EXTRA_FORCE_PICKER)));
        showHome();
        if (force) {
            openPicker();
        }
    }

    private void showHome() {
        boolean hasRom = RomStore.hasRom(this);
        status.setText(hasRom ? getString(R.string.home_ready)
                              : getString(R.string.rom_prompt, BuildConfig.ROM_FILE));
        pick.setText(hasRom ? R.string.shortcut_change_rom : R.string.rom_pick);
        int gameButtons = hasRom ? View.VISIBLE : View.GONE;
        play.setVisibility(gameButtons);
        mods.setVisibility(gameButtons);
        touch.setVisibility(gameButtons);
        updateTouchLabel();
        (hasRom ? play : pick).requestFocus();
    }

    private void updateTouchLabel() {
        int[] labels = { R.string.touch_auto, R.string.touch_always, R.string.touch_never };
        touch.setText(getString(R.string.touch_label, getString(labels[touchMode(this)])));
    }

    private void openPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // .sfc/.smc have no registered MIME type, so anything is offered.
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_PICK_ROM);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_ROM || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        setBusy(true);
        status.setText(R.string.rom_checking);
        new Thread(() -> {
            RomStore.ImportResult result = RomStore.importFrom(getApplicationContext(), uri);
            runOnUiThread(() -> onImported(result));
        }, "rom-import").start();
    }

    private void onImported(RomStore.ImportResult result) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        setBusy(false);
        if (result.ok) {
            showHome();
        } else if (result.error != null) {
            status.setText(getString(R.string.rom_error, result.error));
        } else {
            status.setText(getString(R.string.rom_mismatch, BuildConfig.ROM_FILE, result.sha256));
        }
    }

    private void setBusy(boolean busy) {
        pick.setEnabled(!busy);
        play.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void startGame() {
        RomStore.seedConfig(this);
        RomStore.applyAndroidDefaults(this);
        try {
            ModCatalog.installPackages(this);
        } catch (IOException e) {
            // Without the catalog the host runs with mods unavailable.
        }
        Intent intent = new Intent(this, GameActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        finish();
    }
}
