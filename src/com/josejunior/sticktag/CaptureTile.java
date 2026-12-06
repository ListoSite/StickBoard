package com.josejunior.sticktag;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** 7.0 — Botão «Guardar sticker» nas definições rápidas (funciona em qualquer app). */
public class CaptureTile extends TileService {
    @Override
    public void onStartListening() {
        Tile t = getQsTile();
        if (t == null) return;
        t.setState(Tile.STATE_INACTIVE);
        t.updateTile();
    }

    @Override
    public void onClick() {
        BubbleService b = BubbleService.inst;
        if (b != null && Build.VERSION.SDK_INT >= 30) {
            // 7.0.2: print da acessibilidade (sem pergunta); a bolha fecha a barra das notificações
            b.startCapture(true);
            return;
        }
        Intent it;
        if (BubbleService.inst == null) {
            // sem a bolha (acessibilidade) não há ecrã de escolha: abre a app a explicar
            it = new Intent(this, MainActivity.class).setAction(MainActivity.ACTION_CAP_NEED_BUBBLE);
        } else {
            CaptureService s = CaptureService.inst;
            if (s != null) s.endAll(null);
            BubbleService.inst.capturing(true);
            it = new Intent(this, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
        }
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 1, it, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                TileService.class.getMethod("startActivityAndCollapse", PendingIntent.class).invoke(this, pi);
            } else startActivityAndCollapse(it);
        } catch (Exception e) {
            try { startActivity(it); } catch (Exception ignored) {}
        }
    }
}
