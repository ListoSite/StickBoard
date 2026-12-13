package com.josejunior.sticktag;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;

/**
 * 7.1 — Apanha durante 12 s o som que o telemóvel toca (AudioPlaybackCapture, Android 10+),
 * para guardar o som de um sticker que tocas no WhatsApp. Nada sai do telemóvel.
 * Se o WhatsApp não deixar apanhar o som, a gravação fica em silêncio e a app avisa.
 */
public class SoundCapService extends Service {
    static final String CH = "sticktag-snd";
    static final int NOTE_ID = 7102;
    static final int MS = 12000;
    final Handler ui = new Handler(Looper.getMainLooper());
    volatile boolean stop = false;
    MediaProjection mp;
    Thread th;
    String pack, file;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent it, int flags, int startId) {
        if (it != null && "stop".equals(it.getAction())) { stop = true; return START_NOT_STICKY; }
        startFg();
        if (it == null || Build.VERSION.SDK_INT < 29 || th != null) { if (th == null) finish(); return START_NOT_STICKY; }
        pack = it.getStringExtra("pack");
        file = it.getStringExtra("file");
        try {
            MediaProjectionManager m = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            mp = m.getMediaProjection(it.getIntExtra("code", 0), (Intent) it.getParcelableExtra("data"));
        } catch (Exception e) { mp = null; }
        if (mp == null) { deliver(null, "Não deu para apanhar o som."); return START_NOT_STICKY; }
        mp.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stop = true; }
        }, ui);
        th = new Thread(new Runnable() { @Override public void run() { record(); } }, "sticktag-snd");
        th.start();
        return START_NOT_STICKY;
    }

    void startFg() {
        try {
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                nm.createNotificationChannel(new NotificationChannel(CH, "Apanhar o som dos stickers", NotificationManager.IMPORTANCE_LOW));
                b = new Notification.Builder(this, CH);
            } else b = new Notification.Builder(this);
            Intent st = new Intent(this, SoundCapService.class).setAction("stop");
            PendingIntent pi = PendingIntent.getService(this, 1, st, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            b.setSmallIcon(R.drawable.ic_cap).setContentTitle("A ouvir o som (12 s)")
                    .setContentText("Toca no sticker com som no WhatsApp. Nada sai do telemóvel.").setOngoing(true)
                    .addAction(new Notification.Action.Builder(null, "Parar", pi).build());
            Notification n = b.build();
            int type = 32; // FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            boolean mic = Build.VERSION.SDK_INT < 23 || checkSelfPermission("android.permission.RECORD_AUDIO") == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (mic) type |= 128; // FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (Build.VERSION.SDK_INT >= 29) {
                try { startForeground(NOTE_ID, n, type); } catch (Exception e) { startForeground(NOTE_ID, n, 32); }
            } else startForeground(NOTE_ID, n);
        } catch (Exception ignored) {}
    }

    void record() {
        AudioRecord ar = null;
        short[] all = new short[Sound.RATE * MS / 1000];
        int n = 0;
        String error = null;
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(mp)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(Sound.RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
            int min = AudioRecord.getMinBufferSize(Sound.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            ar = new AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(Math.max(min * 4, 48000))
                    .setAudioPlaybackCaptureConfig(cfg).build();
            ar.startRecording();
            short[] buf = new short[2400];
            long end = System.currentTimeMillis() + MS;
            while (!stop && System.currentTimeMillis() < end && n < all.length) {
                int r = ar.read(buf, 0, Math.min(buf.length, all.length - n));
                if (r <= 0) { if (r < 0) break; continue; }
                System.arraycopy(buf, 0, all, n, r);
                n += r;
            }
        } catch (SecurityException e) {
            error = "Sem autorização para apanhar o som.";
        } catch (Exception e) {
            error = "Este telemóvel não deixou apanhar o som.";
        } finally {
            try { if (ar != null) { ar.stop(); ar.release(); } } catch (Exception ignored) {}
        }
        JSONObject o = null;
        if (error == null) {
            try {
                File dir = Sound.dir(this);
                File[] old = dir.listFiles();
                if (old != null) for (File f : old) if (f.getName().startsWith("cap")) f.delete();
                File out = new File(dir, "cap" + System.currentTimeMillis() + ".wav");
                Sound.writeWav(out, all, n, Sound.RATE);
                short[] got = new short[n];
                System.arraycopy(all, 0, got, 0, n);
                int pk = Sound.peak(got);
                o = new JSONObject().put("url", "c/snd/" + out.getName()).put("src", "cap").put("ms", (long) n * 1000 / Sound.RATE)
                        .put("silent", pk < 200).put("peak", pk);
            } catch (Exception e) { error = "Não consegui guardar o som apanhado."; }
        }
        deliver(o, error);
    }

    /** Volta ao StickTag com o som (ou com o erro). */
    void deliver(final JSONObject o, final String error) {
        ui.post(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject r = o != null ? o : new JSONObject();
                    if (error != null) r.put("error", error);
                    if (pack != null) r.put("pack", pack);
                    if (file != null) r.put("file", file);
                    Context c = BubbleService.inst != null ? BubbleService.inst : SoundCapService.this;
                    Intent it = new Intent(c, MainActivity.class).setAction(MainActivity.ACTION_SOUND).putExtra("snd", r.toString())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { c.startActivity(it); }
                    catch (Exception e) { Toast.makeText(getApplicationContext(), "Abre o StickTag para veres o som apanhado.", Toast.LENGTH_LONG).show(); }
                } catch (Exception ignored) {}
                finish();
            }
        });
    }

    void finish() {
        MediaProjection m = mp; mp = null;
        try { if (m != null) m.stop(); } catch (Exception ignored) {}
        try { stopForeground(true); } catch (Exception ignored) {}
        stopSelf();
    }
}
