package com.josejunior.sticktag;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 7.0 — Janela invisível que pede ao Android autorização para gravar o ecrã
 * (a pergunta «Começar a gravar?») e depois liga o CaptureService.
 */
public class CaptureActivity extends Activity {
    static final int REQ = 71;

    /** Começa a guardar um sticker do ecrã (botão 📸 ou definições rápidas). */
    static void start(Context c) { start(c, null, 0); }

    /** rect = sticker já escolhido no print (x, y, w, h): o serviço só grava esse bocado durante ms. */
    static void start(Context c, int[] rect, int ms) {
        CaptureService s = CaptureService.inst;
        if (s != null) s.endAll(null);
        BubbleService b = BubbleService.inst;
        if (b != null) b.capturing(true);
        Intent it = new Intent(c, CaptureActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        if (rect != null) it.putExtra("rect", rect).putExtra("ms", ms);
        try { c.startActivity(it); } catch (Exception e) { if (b != null) b.capturing(false); }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        overridePendingTransition(0, 0);
        if (state != null) return; // já pediu (ex.: o ecrã rodou)
        try {
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(m.createScreenCaptureIntent(), REQ);
        } catch (Exception e) {
            Toast.makeText(this, "Este telemóvel não deixa gravar o ecrã.", Toast.LENGTH_LONG).show();
            done();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req != REQ) return;
        if (res == RESULT_OK && data != null) {
            Intent s = new Intent(this, CaptureService.class).putExtra("code", res).putExtra("data", data);
            int[] rect = getIntent().getIntArrayExtra("rect");
            if (rect != null) s.putExtra("rect", rect).putExtra("ms", getIntent().getIntExtra("ms", 3000));
            try {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(s); else startService(s);
            } catch (Exception e) {
                Toast.makeText(this, "Não deu para gravar o ecrã.", Toast.LENGTH_LONG).show();
                BubbleService b = BubbleService.inst;
                if (b != null) b.capturing(false);
            }
        } else {
            BubbleService b = BubbleService.inst;
            if (b != null) b.capturing(false);
        }
        done();
    }

    void done() {
        finish();
        overridePendingTransition(0, 0);
    }
}
