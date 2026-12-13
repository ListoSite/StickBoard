package com.josejunior.sticktag;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 7.1 — Janela invisível que pede ao Android autorização para apanhar o som que o telemóvel toca
 * (a mesma pergunta da gravação do ecrã), liga o SoundCapService e abre o WhatsApp para tocares no sticker.
 */
public class SoundCapActivity extends Activity {
    static final int REQ = 72;

    static void start(Context c, String packId, String file) {
        Intent it = new Intent(c, SoundCapActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra("pack", packId).putExtra("file", file);
        try { c.startActivity(it); } catch (Exception ignored) {}
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        overridePendingTransition(0, 0);
        if (state != null) return;
        try {
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(m.createScreenCaptureIntent(), REQ);
        } catch (Exception e) {
            Toast.makeText(this, "Este telemóvel não deixa apanhar o som.", Toast.LENGTH_LONG).show();
            done();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != REQ) return;
        if (res == RESULT_OK && data != null) {
            Intent s = new Intent(this, SoundCapService.class).putExtra("code", res).putExtra("data", data)
                    .putExtra("pack", getIntent().getStringExtra("pack")).putExtra("file", getIntent().getStringExtra("file"));
            try {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(s); else startService(s);
                // abre o WhatsApp para tocares no sticker com som
                Intent wa = getPackageManager().getLaunchIntentForPackage(MainActivity.WA);
                if (wa == null) wa = getPackageManager().getLaunchIntentForPackage(MainActivity.WA_B);
                if (wa != null) { wa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(wa); }
                Toast.makeText(this, "A ouvir durante 12 s: toca no sticker com som no WhatsApp.", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Não deu para apanhar o som.", Toast.LENGTH_LONG).show();
            }
        }
        done();
    }

    void done() {
        finish();
        overridePendingTransition(0, 0);
    }
}
