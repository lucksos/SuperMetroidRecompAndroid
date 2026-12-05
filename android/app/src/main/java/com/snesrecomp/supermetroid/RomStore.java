package com.snesrecomp.supermetroid;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * The player's own ROM, copied into the app's private storage.
 *
 * The native host looks for {@link BuildConfig#ROM_FILE} beside its
 * "executable", which on Android is the directory SDL reports as internal
 * storage (Context.getFilesDir()). Android gives no file-system path to a
 * document the player picks, so the bytes are copied there once. The ROM is
 * never bundled with the APK.
 */
final class RomStore {
    /** Largest image accepted: 6 MiB ExHiROM plus a copier header. */
    private static final int MAX_ROM_BYTES = 6 * 1024 * 1024 + 512;
    private static final int COPIER_HEADER = 512;

    static final class ImportResult {
        final boolean ok;
        final String sha256;
        final String error;

        private ImportResult(boolean ok, String sha256, String error) {
            this.ok = ok;
            this.sha256 = sha256;
            this.error = error;
        }
    }

    private RomStore() {}

    static File romFile(Context context) {
        return new File(context.getFilesDir(), BuildConfig.ROM_FILE);
    }

    static boolean hasRom(Context context) {
        File rom = romFile(context);
        return rom.isFile() && rom.length() > 0;
    }

    /**
     * Copies the repository's config.ini (shipped as an asset) into the data
     * directory the first time. The host reads and writes that copy, so an
     * existing file is the player's and is never replaced.
     */
    static void seedConfig(Context context) {
        File config = new File(context.getFilesDir(), "config.ini");
        if (config.exists()) {
            return;
        }
        File partial = new File(context.getFilesDir(), "config.ini.part");
        try (InputStream in = context.getAssets().open("config.ini");
             FileOutputStream out = new FileOutputStream(partial)) {
            byte[] buffer = new byte[16 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
        } catch (IOException e) {
            // No asset: the host falls back to its built-in defaults.
            partial.delete();
            return;
        }
        if (!partial.renameTo(config)) {
            partial.delete();
        }
    }

    /**
     * Reads the picked document, drops a 512-byte copier header if present,
     * checks the bare image against rom_identity.txt and stores it atomically.
     * Runs on a worker thread: it does file and hashing I/O.
     */
    static ImportResult importFrom(Context context, Uri uri) {
        byte[] image;
        try {
            image = readAll(context.getContentResolver(), uri);
        } catch (IOException e) {
            return new ImportResult(false, null, e.getMessage());
        }
        if (image == null) {
            return new ImportResult(false, null, "too large");
        }
        if (image.length % 1024 == COPIER_HEADER) {
            image = Arrays.copyOfRange(image, COPIER_HEADER, image.length);
        }
        String sha256 = sha256Hex(image);
        if (!BuildConfig.ROM_SHA256.isEmpty() && !BuildConfig.ROM_SHA256.equalsIgnoreCase(sha256)) {
            return new ImportResult(false, sha256, null);
        }
        File target = romFile(context);
        File partial = new File(target.getParentFile(), target.getName() + ".part");
        try (FileOutputStream out = new FileOutputStream(partial)) {
            out.write(image);
            out.getFD().sync();
        } catch (IOException e) {
            partial.delete();
            return new ImportResult(false, sha256, e.getMessage());
        }
        if (!partial.renameTo(target)) {
            partial.delete();
            return new ImportResult(false, sha256, "could not store the ROM");
        }
        return new ImportResult(true, sha256, null);
    }

    private static byte[] readAll(ContentResolver resolver, Uri uri) throws IOException {
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                throw new IOException("could not open the file");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(4 * 1024 * 1024);
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_ROM_BYTES) {
                    return null;
                }
            }
            return out.toByteArray();
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
