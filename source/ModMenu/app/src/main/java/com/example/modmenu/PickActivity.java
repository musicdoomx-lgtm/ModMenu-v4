package com.example.modmenu;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/** Activity tembus pandang untuk memilih file script. */
public class PickActivity extends Activity {
    private static final int MAX_BYTES = 100_000;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        startActivityForResult(pick, 1);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        String text = null;
        if (result == RESULT_OK && data != null) {
            Uri uri = data.getData();
            String name = name(uri).toLowerCase(Locale.ROOT);
            if (!name.endsWith(".js") && !name.endsWith(".txt")) {
                toast("Hanya file .js atau .txt");
            } else {
                try {
                    text = read(uri);
                } catch (IOException | SecurityException e) {
                    toast("Gagal membaca: " + e.getMessage());
                }
            }
        }
        if (MenuService.instance != null) MenuService.instance.picked(text);
        finish();
    }

    private String name(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        }
        return "";
    }

    private String read(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("file kosong");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_BYTES) throw new IOException("file lebih dari 100 KB");
            }
            return out.toString("UTF-8").replace("\uFEFF", "");
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
