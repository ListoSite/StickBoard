package com.josejunior.sticktag;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;

/**
 * 7.0 — Guardar stickers do ecrã (TikTok e outras apps).
 * Usa a gravação do ecrã do Android: tira uma imagem do ecrã para escolheres o sticker e,
 * se for animado, grava só esse bocado durante uns segundos. Nada sai do telemóvel.
 */
public class CaptureService extends Service {
    static volatile CaptureService inst;
    static final int NOTE_ID = 7071;
    static final String CH = "capture";
    /** Lado máximo de cada imagem guardada (o sticker final tem 512×512). */
    static final int MAX_SIDE = 512;
    static final int MAX_FRAMES = 120;

    final Handler ui = new Handler(Looper.getMainLooper());
    final Object lock = new Object();
    MediaProjection mp;
    VirtualDisplay vd;
    ImageReader reader;
    HandlerThread th;
    Handler bg;
    int W, H, dpi;
    Image held;             // a imagem mais recente do ecrã (fora da gravação)
    Bitmap screen;          // o ecrã congelado onde escolhes o sticker
    int snapTries = 0;
    boolean ended = false;

    // gravação do bocado escolhido
    volatile boolean recording = false;
    Rect rec;
    long recStart, recEnd, lastSample;
    final ArrayList<Bitmap> frames = new ArrayList<Bitmap>();
    final ArrayList<Long> times = new ArrayList<Long>();
    int[] prevPx, curPx;
    byte[] row;

    @Override public IBinder onBind(Intent i) { return null; }

    static File capDir(Context c) {
        File d = new File(c.getCacheDir(), "create/cap");
        d.mkdirs();
        return d;
    }

    @Override
    public int onStartCommand(Intent it, int flags, int startId) {
        startFg();
        if (it == null) { endAll("Não deu para gravar o ecrã."); return START_NOT_STICKY; }
        if (mp != null) { endAll(null); return START_NOT_STICKY; } // já havia uma captura: não misturar
        inst = this;
        ended = false;
        // limpa as capturas antigas
        File[] old = capDir(this).listFiles();
        if (old != null) for (File f : old) f.delete();
        int code = it.getIntExtra("code", 0);
        Intent data = it.getParcelableExtra("data");
        try {
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            mp = m.getMediaProjection(code, data);
        } catch (Exception e) { mp = null; }
        if (mp == null) { endAll("Não deu para gravar o ecrã."); return START_NOT_STICKY; }
        th = new HandlerThread("sticktag-cap");
        th.start();
        bg = new Handler(th.getLooper());
        mp.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() {
                ui.post(new Runnable() { @Override public void run() { endAll(null); } });
            }
        }, ui);
        DisplayMetrics dm = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
        W = dm.widthPixels; H = dm.heightPixels; dpi = dm.densityDpi;
        try {
            reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 3);
            reader.setOnImageAvailableListener(listener, bg);
            vd = mp.createVirtualDisplay("StickTag", W, H, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, bg);
        } catch (Exception e) { endAll("Não deu para gravar o ecrã."); return START_NOT_STICKY; }
        final int[] pre = it.getIntArrayExtra("rect");
        if (pre != null && pre.length == 4) {
            // 7.0.2: o sticker já foi escolhido no print (sem pergunta): só grava esse bocado
            final int pms = it.getIntExtra("ms", 3000);
            ui.postDelayed(new Runnable() {
                @Override public void run() { begin(pre[0], pre[1], pre[2], pre[3], true, pms); }
            }, 900);
            return START_NOT_STICKY;
        }
        // espera que a janela «Começar a gravar?» desapareça
        bg.postDelayed(snap, 900);
        return START_NOT_STICKY;
    }

    void startFg() {
        try {
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                nm.createNotificationChannel(new NotificationChannel(CH, "Guardar stickers do ecrã", NotificationManager.IMPORTANCE_LOW));
                b = new Notification.Builder(this, CH);
            } else b = new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_cap).setContentTitle("A guardar um sticker do ecrã")
                    .setContentText("Escolhe o sticker. Nada sai do telemóvel.").setOngoing(true);
            Notification n = b.build();
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, n, 32 /* FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION */);
            else startForeground(NOTE_ID, n);
        } catch (Exception ignored) {}
    }

    final ImageReader.OnImageAvailableListener listener = new ImageReader.OnImageAvailableListener() {
        @Override public void onImageAvailable(ImageReader r) {
            Image img;
            try { img = r.acquireLatestImage(); } catch (Exception e) { return; }
            if (img == null) return;
            if (recording) {
                try { sample(img, false); } catch (Exception ignored) {} finally { img.close(); }
                return;
            }
            synchronized (lock) {
                if (held != null) held.close();
                held = img;
            }
        }
    };

    Image takeHeld() {
        synchronized (lock) { Image i = held; held = null; return i; }
    }

    /** Tira a imagem do ecrã e mostra o ecrã de escolher o sticker. */
    final Runnable snap = new Runnable() {
        @Override public void run() {
            if (ended) return;
            Image img = takeHeld();
            if (img == null) {
                if (++snapTries < 12) { bg.postDelayed(this, 200); return; }
                endAll("Não consegui ver o ecrã. Tenta outra vez.");
                return;
            }
            try { screen = toBitmap(img); } catch (Exception e) { screen = null; } finally { img.close(); }
            if (screen == null) { endAll("Não consegui ver o ecrã. Tenta outra vez."); return; }
            if (mostlyBlack(screen)) { endAll("Esta app não deixa gravar o ecrã (fica tudo preto)."); return; }
            try {
                FileOutputStream o = new FileOutputStream(new File(capDir(CaptureService.this), "screen.jpg"));
                try { screen.compress(Bitmap.CompressFormat.JPEG, 88, o); } finally { o.close(); }
            } catch (Exception e) { endAll("Não consegui guardar a imagem do ecrã."); return; }
            ui.post(new Runnable() {
                @Override public void run() {
                    BubbleService b = BubbleService.inst;
                    if (b == null) { endAll("Liga a bolha do StickTag (acessibilidade) para guardar stickers."); return; }
                    b.showCapture(W, H);
                }
            });
        }
    };

    static Bitmap toBitmap(Image img) {
        Image.Plane p = img.getPlanes()[0];
        ByteBuffer buf = p.getBuffer();
        int ps = p.getPixelStride(), rs = p.getRowStride(), w = img.getWidth(), h = img.getHeight();
        int bw = rs / ps;
        Bitmap b = Bitmap.createBitmap(bw, h, Bitmap.Config.ARGB_8888);
        buf.rewind();
        b.copyPixelsFromBuffer(buf);
        if (bw != w) { Bitmap c = Bitmap.createBitmap(b, 0, 0, w, h); b.recycle(); b = c; }
        return b;
    }

    static boolean mostlyBlack(Bitmap b) {
        int n = 0, dark = 0;
        for (int y = 0; y < b.getHeight(); y += 37) for (int x = 0; x < b.getWidth(); x += 29) {
            int c = b.getPixel(x, y);
            n++;
            if (((c >> 16) & 0xff) < 8 && ((c >> 8) & 0xff) < 8 && (c & 0xff) < 8) dark++;
        }
        return n > 0 && dark > n * 0.985;
    }

    /** Guarda o bocado escolhido de uma imagem do ecrã (só se mudou desde a última). */
    void sample(Image img, boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && (now < recStart || now > recEnd)) return;
        if (!force && lastSample > 0 && now - lastSample < 30) return; // 7.0.3: apanha todas as mudanças (até ~33 por segundo)
        if (frames.size() >= MAX_FRAMES) return;
        Image.Plane p = img.getPlanes()[0];
        ByteBuffer buf = p.getBuffer();
        int rs = p.getRowStride(), ps = p.getPixelStride();
        int rw = rec.width(), rh = rec.height();
        if (rec.right > img.getWidth() || rec.bottom > img.getHeight()) return;
        int n = rw * rh;
        if (curPx == null || curPx.length != n) curPx = new int[n];
        if (row == null || row.length != rw * ps) row = new byte[rw * ps];
        for (int y = 0; y < rh; y++) {
            buf.position((rec.top + y) * rs + rec.left * ps);
            buf.get(row, 0, rw * ps);
            int o = y * rw;
            for (int x = 0, i = 0; x < rw; x++, i += ps)
                curPx[o + x] = 0xff000000 | ((row[i] & 0xff) << 16) | ((row[i + 1] & 0xff) << 8) | (row[i + 2] & 0xff);
        }
        lastSample = now;
        if (prevPx != null && Arrays.equals(curPx, prevPx)) return; // igual à anterior: a anterior fica mais tempo
        frames.add(fit(Bitmap.createBitmap(curPx, rw, rh, Bitmap.Config.ARGB_8888)));
        times.add(now);
        int[] t = prevPx; prevPx = curPx; curPx = t;
    }

    static Bitmap fit(Bitmap b) {
        int m = Math.max(b.getWidth(), b.getHeight());
        if (m <= MAX_SIDE) return b;
        float s = MAX_SIDE / (float) m;
        Bitmap c = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * s)), Math.max(1, Math.round(b.getHeight() * s)), true);
        if (c != b) b.recycle();
        return c;
    }

    /**
     * Escolheste o sticker (em píxeis do ecrã). Parado: recorta já da imagem do ecrã.
     * Animado: espera que o ecrã de escolha desapareça e grava esse bocado durante ms.
     */
    void begin(int x, int y, int w, int h, final boolean anim, int ms) {
        if (ended || (screen == null && !anim)) return;
        x = Math.max(0, Math.min(W - 2, x)); y = Math.max(0, Math.min(H - 2, y));
        w = Math.max(2, Math.min(W - x, w)); h = Math.max(2, Math.min(H - y, h));
        final Rect r = new Rect(x, y, x + w, y + h);
        rec = r;
        if (!anim) {
            bg.post(new Runnable() {
                @Override public void run() {
                    frames.add(fit(Bitmap.createBitmap(screen, r.left, r.top, r.width(), r.height())));
                    times.add(SystemClock.uptimeMillis());
                    finish(false, SystemClock.uptimeMillis() + 100, false);
                }
            });
            return;
        }
        final int dur = ms <= 0 ? 4500 : Math.max(1000, Math.min(7000, ms)); // 0 = Auto
        final BubbleService b = BubbleService.inst;
        if (b != null) b.showPill(r, dur);
        bg.postDelayed(new Runnable() {
            @Override public void run() {
                if (ended) return;
                frames.clear(); times.clear(); prevPx = null; lastSample = 0;
                recStart = SystemClock.uptimeMillis();
                recEnd = recStart + dur;
                Image img = takeHeld();
                if (img != null) { try { sample(img, true); } catch (Exception ignored) {} finally { img.close(); } }
                recording = true;
            }
        }, 400);
        bg.postDelayed(new Runnable() {
            @Override public void run() {
                if (ended) return;
                recording = false;
                if (frames.isEmpty()) {
                    // o ecrã não mudou nada desde que escolheste: usa a imagem congelada
                    if (screen == null) { endAll("Não consegui gravar o sticker. Tenta outra vez."); return; }
                    frames.add(fit(Bitmap.createBitmap(screen, r.left, r.top, r.width(), r.height())));
                    times.add(recStart);
                }
                finish(true, recEnd, true);
            }
        }, 400 + dur + 60);
    }

    /** Grava as imagens em PNG e abre a app para tirares o fundo e escolheres o pack. */
    void finish(boolean wantAnim, long end, boolean recorded) {
        final String json = deliverJson(this, frames, times, end, wantAnim);
        ui.post(new Runnable() {
            @Override public void run() {
                endAll(json == null ? "Não consegui guardar a captura." : null);
                if (json != null) openApp(CaptureService.this, json);
            }
        });
    }

    /** Grava as imagens (PNG) e devolve o JSON para a app, ou null se falhou. */
    static String deliverJson(Context c, ArrayList<Bitmap> frames, ArrayList<Long> times, long end, boolean wantAnim) {
        try {
            JSONArray names = new JSONArray(), durs = new JSONArray();
            String base = "k" + Long.toString(System.currentTimeMillis(), 36);
            int n = frames.size();
            int fw = 0, fh = 0;
            for (int i = 0; i < n; i++) {
                Bitmap f = frames.get(i);
                fw = f.getWidth(); fh = f.getHeight();
                String nm = base + "_" + i + ".png";
                FileOutputStream o = new FileOutputStream(new File(capDir(c), nm));
                try { f.compress(Bitmap.CompressFormat.PNG, 100, o); } finally { o.close(); }
                long t = times.get(i), t2 = i + 1 < n ? times.get(i + 1) : end;
                names.put("cap/" + nm);
                durs.put(Math.max(20, t2 - t));
            }
            boolean anim = wantAnim && n > 1;
            JSONObject o = new JSONObject();
            o.put("frames", names).put("durs", durs).put("anim", anim).put("w", fw).put("h", fh);
            if (wantAnim && n <= 1) o.put("note", "Não se mexeu durante a gravação, por isso ficou parado.");
            return o.toString();
        } catch (Exception e) { return null; }
    }

    /** Abre a app com a captura (tem de ser chamado na linha principal). */
    static void openApp(Context fallback, String json) {
        Context c = BubbleService.inst != null ? BubbleService.inst : fallback;
        Intent it = new Intent(c, MainActivity.class).setAction(MainActivity.ACTION_CAPTURED).putExtra("cap", json)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { c.startActivity(it); } catch (Exception e) { Toast.makeText(c.getApplicationContext(), "Não consegui abrir o StickTag.", Toast.LENGTH_LONG).show(); }
    }

    void toast(final String msg) {
        final Context c = getApplicationContext();
        ui.post(new Runnable() { @Override public void run() { Toast.makeText(c, msg, Toast.LENGTH_LONG).show(); } });
    }

    /** Pára a gravação do ecrã e arruma tudo (msg = aviso a mostrar, ou null). */
    void endAll(String msg) {
        if (msg != null) toast(msg);
        if (ended) return;
        ended = true;
        recording = false;
        BubbleService b = BubbleService.inst;
        if (b != null) b.captureEnded();
        Image i = takeHeld();
        if (i != null) try { i.close(); } catch (Exception ignored) {}
        try { if (vd != null) vd.release(); } catch (Exception ignored) {}
        vd = null;
        try { if (reader != null) reader.close(); } catch (Exception ignored) {}
        reader = null;
        MediaProjection m = mp; mp = null;
        try { if (m != null) m.stop(); } catch (Exception ignored) {}
        final HandlerThread t = th; th = null;
        if (t != null) {
            // as imagens ficam para o fim da fila de trabalho, depois fecha a linha
            new Handler(t.getLooper()).post(new Runnable() {
                @Override public void run() {
                    for (Bitmap f : frames) try { f.recycle(); } catch (Exception ignored) {}
                    frames.clear(); times.clear();
                    if (screen != null) { screen.recycle(); screen = null; }
                    t.quit();
                }
            });
        }
        if (inst == this) inst = null;
        try { stopForeground(true); } catch (Exception ignored) {}
        stopSelf();
    }

    @Override public void onDestroy() {
        if (!ended) endAll(null);
        super.onDestroy();
    }
}
