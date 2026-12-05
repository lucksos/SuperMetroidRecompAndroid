package com.snesrecomp.supermetroid;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * Launcher entry. Starts the game when the player's ROM is already stored;
 * otherwise asks for it through the system file picker (Storage Access
 * Framework, so no storage permission is needed).
 */
public class RomImportActivity extends Activity {
    /** Set by the "Change ROM" launcher shortcut (res/xml/shortcuts.xml). */
    static final String EXTRA_FORCE_PICKER = "com.snesrecomp.supermetroid.FORCE_PICKER";

    private static final int REQUEST_PICK_ROM = 1;

    private TextView status;
    private Button pick;
    private ProgressBar progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Launcher shortcuts deliver XML extras as strings.
        Bundle extras = getIntent().getExtras();
        boolean force = extras != null
            && "true".equals(String.valueOf(extras.get(EXTRA_FORCE_PICKER)));
        if (!force && savedInstanceState == null && RomStore.hasRom(this)) {
            startGame();
            return;
        }
        setContentView(R.layout.activity_rom_import);
        status = findViewById(R.id.rom_status);
        pick = findViewById(R.id.rom_pick);
        progress = findViewById(R.id.rom_progress);
        status.setText(getString(R.string.rom_prompt, BuildConfig.ROM_FILE));
        pick.setOnClickListener(v -> openPicker());
        // A controller's A/confirm button reaches a focused Button as a click.
        pick.requestFocus();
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
            startGame();
        } else if (result.error != null) {
            status.setText(getString(R.string.rom_error, result.error));
        } else {
            status.setText(getString(R.string.rom_mismatch, BuildConfig.ROM_FILE, result.sha256));
        }
    }

    private void setBusy(boolean busy) {
        pick.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void startGame() {
        RomStore.seedConfig(this);
        Intent intent = new Intent(this, GameActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        finish();
    }
}
