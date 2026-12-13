package com.josejunior.sticktag;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 7.1 — Sons dos stickers (o WhatsApp aceita-os nos packs desde 10/12/2026, versão 2.26.48.10+).
 * Regras do WhatsApp: Opus em Ogg (.opus, recomendado) ou AAC em MP4 (.m4a, sem lista de edição «edts»),
 * no máximo 1 MB e 10 s. Se um som falhar, o WhatsApp recusa o pack inteiro, por isso tudo é verificado aqui.
 */
final class Sound {
    private Sound() {}

    static final int MAX_MS = 10000;
    static final int MAX_BYTES = 1000000;
    static final int RATE = 48000;
    /** Cortamos um pouco abaixo dos 10 s: o Opus acrescenta um bocadinho de atraso no início. */
    static final int SAFE_MS = 9800;
    static final int MAX_SRC_MS = 60000;
    static final int TIMEOUT = 10000;

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "create/snd");
        d.mkdirs();
        return d;
    }

    /** Nome do ficheiro de som de um sticker (máx. 128 caracteres, sem / nem ..). */
    static String nameFor(String stickerFile, String ext) {
        String stem = stickerFile;
        int dot = stem.lastIndexOf('.');
        if (dot > 0) stem = stem.substring(0, dot);
        stem = stem.replaceAll("[^A-Za-z0-9_-]", "_");
        if (stem.length() > 100) stem = stem.substring(0, 100);
        return "snd_" + stem + "." + ext;
    }

    /* ---------------- ler o som (áudio ou vídeo) para mono 48 kHz ---------------- */

    static final class Buf {
        short[] a = new short[48000];
        int n;
        void add(int v) {
            if (n == a.length) {
                short[] b = new short[a.length * 2];
                System.arraycopy(a, 0, b, 0, n);
                a = b;
            }
            a[n++] = (short) v;
        }
        short[] get() {
            short[] r = new short[n];
            System.arraycopy(a, 0, r, 0, n);
            return r;
        }
    }

    /** Lê o bocado [startMs, startMs + lenMs) de um ficheiro de áudio ou vídeo, em mono a 48 kHz. */
    static short[] decode(String path, long startMs, long lenMs) throws Exception {
        if (lenMs <= 0 || lenMs > MAX_SRC_MS) lenMs = MAX_SRC_MS;
        if (path.toLowerCase().endsWith(".wav")) {
            short[] w = readWav(path, startMs, lenMs);
            if (w != null) return w;
        }
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        try {
            ex.setDataSource(path);
            int track = -1;
            MediaFormat inF = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { track = i; inF = f; break; }
            }
            if (track < 0) throw new Exception("este ficheiro não tem som");
            ex.selectTrack(track);
            long startUs = startMs * 1000L, endUs = startUs + lenMs * 1000L;
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            dec = MediaCodec.createDecoderByType(inF.getString(MediaFormat.KEY_MIME));
            dec.configure(inF, null, null, 0);
            dec.start();
            int srcRate = inF.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int ch = Math.max(1, inF.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
            boolean flt = false;
            Buf out = new Buf();
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false, past = false;
            int idle = 0;
            while (!outDone) {
                if (!inDone) {
                    int ii = dec.dequeueInputBuffer(TIMEOUT);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int sz = b == null ? -1 : ex.readSampleData(b, 0);
                        long t = ex.getSampleTime();
                        if (sz < 0 || t > endUs + 300000) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            dec.queueInputBuffer(ii, 0, sz, Math.max(0, t), 0);
                            ex.advance();
                        }
                    }
                }
                int oi = dec.dequeueOutputBuffer(bi, TIMEOUT);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = Math.max(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    flt = of.containsKey("pcm-encoding") && of.getInteger("pcm-encoding") == 4;
                } else if (oi >= 0) {
                    idle = 0;
                    ByteBuffer ob = dec.getOutputBuffer(oi);
                    if (ob != null && bi.size > 0 && !past) {
                        ob.position(bi.offset);
                        ob.limit(bi.offset + bi.size);
                        ob.order(ByteOrder.LITTLE_ENDIAN);
                        int bytesPer = flt ? 4 : 2;
                        int frames = bi.size / (bytesPer * ch);
                        long t0 = bi.presentationTimeUs;
                        for (int f = 0; f < frames; f++) {
                            long t = t0 + (long) f * 1000000L / srcRate;
                            int sum = 0;
                            for (int k = 0; k < ch; k++) {
                                int v = flt ? (int) Math.max(-32768, Math.min(32767, ob.getFloat() * 32767f)) : ob.getShort();
                                sum += v;
                            }
                            if (t < startUs) continue;
                            if (t >= endUs) { past = true; break; }
                            out.add(sum / ch);
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || past) outDone = true;
                } else if (inDone && ++idle > 50) {
                    outDone = true; // descodificador parado
                }
            }
            return resample(out.get(), srcRate);
        } finally {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) {}
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    /** WAV PCM 16 bits (o que a gravação do som do telemóvel escreve). null = não é um WAV simples. */
    static short[] readWav(String path, long startMs, long lenMs) {
        RandomAccessFile f = null;
        try {
            f = new RandomAccessFile(path, "r");
            byte[] h = new byte[44];
            f.readFully(h);
            if (h[0] != 'R' || h[1] != 'I' || h[2] != 'F' || h[3] != 'F' || h[8] != 'W' || h[9] != 'A') return null;
            ByteBuffer bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
            int fmt = bb.getShort(20), ch = bb.getShort(22), rate = bb.getInt(24), bits = bb.getShort(34);
            if (fmt != 1 || bits != 16 || ch < 1) return null;
            long dataLen = f.length() - 44;
            long frame = 2L * ch;
            long from = Math.min(dataLen / frame, startMs * rate / 1000L);
            long count = Math.min(dataLen / frame - from, lenMs * rate / 1000L);
            byte[] d = new byte[(int) (count * frame)];
            f.seek(44 + from * frame);
            f.readFully(d);
            ByteBuffer db = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
            short[] mono = new short[(int) count];
            for (int i = 0; i < count; i++) {
                int s = 0;
                for (int k = 0; k < ch; k++) s += db.getShort();
                mono[i] = (short) (s / ch);
            }
            return resample(mono, rate);
        } catch (Exception e) {
            return null;
        } finally {
            try { if (f != null) f.close(); } catch (IOException ignored) {}
        }
    }

    static short[] resample(short[] s, int from) {
        if (from == RATE || from <= 0 || s.length == 0) return s;
        int n = (int) ((long) s.length * RATE / from);
        short[] r = new short[n];
        double step = (double) from / RATE;
        for (int i = 0; i < n; i++) {
            double p = i * step;
            int a = (int) p;
            double fr = p - a;
            int b = Math.min(a + 1, s.length - 1);
            r[i] = (short) Math.round(s[a] * (1 - fr) + s[b] * fr);
        }
        return r;
    }

    /** Pico (0..32767) — para saber se ficou em silêncio. */
    static int peak(short[] s) {
        int p = 0;
        for (short v : s) { int a = Math.abs(v); if (a > p) p = a; }
        return p;
    }

    /** Põe o volume parecido com o dos outros stickers (o WhatsApp pede volume normalizado) e suaviza as pontas. */
    static void normalize(short[] s) {
        if (s.length == 0) return;
        double sum = 0;
        int pk = 0;
        for (short v : s) { sum += (double) v * v; int a = Math.abs(v); if (a > pk) pk = a; }
        if (pk < 50) return;
        double rms = Math.sqrt(sum / s.length) / 32768.0;
        double g = 0.16 / Math.max(rms, 1e-6);
        g = Math.min(g, 0.89 * 32767.0 / pk);
        g = Math.max(0.3, Math.min(g, 8.0));
        int fade = Math.min(s.length / 4, RATE / 200); // 5 ms
        for (int i = 0; i < s.length; i++) {
            double v = s[i] * g;
            if (i < fade) v *= (double) i / fade;
            else if (i >= s.length - fade) v *= (double) (s.length - 1 - i) / fade;
            s[i] = (short) Math.max(-32768, Math.min(32767, Math.round(v)));
        }
    }

    /** Tira o silêncio do início e do fim (deixa 40 ms). */
    static short[] trimSilence(short[] s) {
        int th = Math.max(300, peak(s) / 40);
        int a = 0, b = s.length - 1;
        while (a < s.length && Math.abs(s[a]) < th) a++;
        while (b > a && Math.abs(s[b]) < th) b--;
        if (a >= b) return s;
        int pad = RATE / 25;
        a = Math.max(0, a - pad);
        b = Math.min(s.length - 1, b + pad);
        short[] r = new short[b - a + 1];
        System.arraycopy(s, a, r, 0, r.length);
        return r;
    }

    /* ---------------- codificar ---------------- */

    /** Codifica mono 48 kHz em Opus (.opus, Ogg; Android 10+) ou AAC (.m4a). */
    static void encode(short[] pcm, File out, boolean opus) throws Exception {
        String mime = opus ? "audio/opus" : "audio/mp4a-latm";
        MediaFormat f = MediaFormat.createAudioFormat(mime, RATE, 1);
        f.setInteger(MediaFormat.KEY_BIT_RATE, opus ? 32000 : 64000);
        if (!opus) f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 960 * 2 * 8);
        MediaCodec enc = MediaCodec.createEncoderByType(mime);
        MediaMuxer mux = null;
        boolean muxStarted = false;
        try {
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            out.delete();
            mux = new MediaMuxer(out.getPath(), opus ? 4 /* MUXER_OUTPUT_OGG (API 29) */ : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int track = -1;
            int frame = opus ? 960 : 1024;
            int pos = 0;
            boolean inDone = false;
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            int idle = 0;
            while (true) {
                if (!inDone) {
                    int ii = enc.dequeueInputBuffer(TIMEOUT);
                    if (ii >= 0) {
                        ByteBuffer b = enc.getInputBuffer(ii);
                        b.clear();
                        b.order(ByteOrder.LITTLE_ENDIAN);
                        int cap = b.capacity() / 2;
                        int n = Math.max(frame, cap - cap % frame);
                        if (n > cap) n = cap;
                        if (pos >= pcm.length) {
                            enc.queueInputBuffer(ii, 0, 0, (long) pos * 1000000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            int take = Math.min(n, pcm.length - pos);
                            int padTo = take;
                            if (take < n && take % frame != 0) padTo = Math.min(n, take + (frame - take % frame));
                            for (int k = 0; k < take; k++) b.putShort(pcm[pos + k]);
                            for (int k = take; k < padTo; k++) b.putShort((short) 0);
                            enc.queueInputBuffer(ii, 0, padTo * 2, (long) pos * 1000000L / RATE, 0);
                            pos += take;
                        }
                    }
                }
                int oi = enc.dequeueOutputBuffer(bi, TIMEOUT);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(enc.getOutputFormat());
                    mux.start();
                    muxStarted = true;
                } else if (oi >= 0) {
                    idle = 0;
                    ByteBuffer ob = enc.getOutputBuffer(oi);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) bi.size = 0;
                    if (ob != null && bi.size > 0 && muxStarted) {
                        ob.position(bi.offset);
                        ob.limit(bi.offset + bi.size);
                        mux.writeSampleData(track, ob, bi);
                    }
                    enc.releaseOutputBuffer(oi, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                } else if (inDone && ++idle > 100) {
                    break;
                }
            }
        } finally {
            try { enc.stop(); } catch (Exception ignored) {}
            try { enc.release(); } catch (Exception ignored) {}
            if (mux != null) {
                try { if (muxStarted) mux.stop(); } catch (Exception ignored) {}
                try { mux.release(); } catch (Exception ignored) {}
            }
        }
        if (!opus) stripEditList(out);
    }

    /* ---------------- verificar como o WhatsApp ---------------- */

    static boolean startsWith(byte[] b, int o, String s) {
        if (o < 0 || o + s.length() > b.length) return false;
        for (int i = 0; i < s.length(); i++) if (b[o + i] != (byte) s.charAt(i)) return false;
        return true;
    }

    static boolean isOggOpus(byte[] b) {
        return b.length >= 47 && startsWith(b, 0, "OggS") && startsWith(b, 28, "OpusHead");
    }

    static long oggOpusMs(byte[] b) {
        int preSkip = (b[38] & 0xFF) | ((b[39] & 0xFF) << 8);
        for (int i = b.length - 27; i >= 0; i--) {
            if (startsWith(b, i, "OggS")) {
                long g = 0;
                for (int k = 7; k >= 0; k--) g = (g << 8) | (b[i + 6 + k] & 0xFF);
                if (g <= preSkip) return -1;
                return (g - preSkip) * 1000 / RATE;
            }
        }
        return -1;
    }

    /** Procura uma caixa MP4 com este tipo entre from e to; devolve {início dos filhos, fim, início da caixa}. */
    static int[] findBox(byte[] b, int from, int to, String type) {
        int o = from;
        while (o + 8 <= to) {
            long size = ((b[o] & 0xFFL) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
            int head = 8;
            if (size == 1 && o + 16 <= to) {
                size = 0;
                for (int k = 0; k < 8; k++) size = (size << 8) | (b[o + 8 + k] & 0xFF);
                head = 16;
            } else if (size == 0) {
                size = to - o;
            }
            if (size < head || o + size > to) return null;
            if (startsWith(b, o + 4, type)) return new int[]{o + head, (int) (o + size), o};
            o += (int) size;
        }
        return null;
    }

    static boolean hasEditList(byte[] b) {
        int[] moov = findBox(b, 0, b.length, "moov");
        if (moov == null) return false;
        int o = moov[0];
        while (o < moov[1]) {
            int[] trak = findBox(b, o, moov[1], "trak");
            if (trak == null) return false;
            if (findBox(b, trak[0], trak[1], "edts") != null) return true;
            o = trak[1];
        }
        return false;
    }

    /** O WhatsApp para Android não aceita .m4a com «edts»: trocamos a caixa por «free» (mesmo tamanho, nada se desloca). */
    static void stripEditList(File f) throws IOException {
        byte[] b = Store.readFile(f);
        int[] moov = findBox(b, 0, b.length, "moov");
        if (moov == null) return;
        boolean changed = false;
        int o = moov[0];
        while (o < moov[1]) {
            int[] trak = findBox(b, o, moov[1], "trak");
            if (trak == null) break;
            int[] e;
            while ((e = findBox(b, trak[0], trak[1], "edts")) != null) {
                b[e[2] + 4] = 'f'; b[e[2] + 5] = 'r'; b[e[2] + 6] = 'e'; b[e[2] + 7] = 'e';
                for (int k = e[0]; k < e[1]; k++) b[k] = 0;
                changed = true;
            }
            o = trak[1];
        }
        if (changed) Store.writeFile(f, b);
    }

    static long m4aMs(File f) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(f.getPath());
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat mf = ex.getTrackFormat(i);
                String m = mf.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/") && mf.containsKey(MediaFormat.KEY_DURATION)) return mf.getLong(MediaFormat.KEY_DURATION) / 1000;
            }
        } catch (Exception ignored) {
        } finally {
            ex.release();
        }
        return -1;
    }

    /** As mesmas regras que o WhatsApp verifica. Devolve a duração em ms, ou lança um erro com a razão. */
    static long check(File f) throws Exception {
        String n = f.getName();
        if (n.length() > 128 || n.contains("/") || n.contains("..")) throw new Exception("nome do som inválido");
        if (!f.exists() || f.length() == 0) throw new Exception("o som ficou vazio");
        if (f.length() > MAX_BYTES) throw new Exception("o som passa de 1 MB");
        byte[] b = Store.readFile(f);
        long ms;
        if (n.endsWith(".opus")) {
            if (!isOggOpus(b)) throw new Exception("o ficheiro .opus não está no formato Ogg Opus");
            ms = oggOpusMs(b);
        } else if (n.endsWith(".m4a")) {
            if (findBox(b, 0, b.length, "ftyp") == null || findBox(b, 0, b.length, "moov") == null) throw new Exception("o ficheiro .m4a não é AAC em MP4");
            if (hasEditList(b)) throw new Exception("o .m4a tem uma lista de edição");
            ms = m4aMs(f);
        } else {
            throw new Exception("o som tem de ser .opus ou .m4a");
        }
        if (ms <= 0) throw new Exception("não consegui ler a duração do som");
        if (ms > MAX_MS) throw new Exception("o som passa dos 10 segundos");
        return ms;
    }

    /**
     * Faz o som de um sticker: lê o bocado escolhido, normaliza, codifica em Opus (ou AAC se o Opus falhar),
     * verifica e guarda em dstDir. Devolve {file, ms, fmt, bytes} ou {error}.
     */
    static JSONObject make(String srcPath, long startMs, long lenMs, File dstDir, String stickerFile) {
        JSONObject r = new JSONObject();
        try {
            if (lenMs <= 0 || lenMs > SAFE_MS) lenMs = SAFE_MS;
            short[] pcm = decode(srcPath, Math.max(0, startMs), lenMs);
            if (pcm.length < RATE / 5) throw new Exception("o bocado escolhido é curto demais");
            if (peak(pcm) < 200) throw new Exception("esse bocado está em silêncio");
            if (pcm.length > (long) RATE * SAFE_MS / 1000) {
                short[] c = new short[RATE * SAFE_MS / 1000];
                System.arraycopy(pcm, 0, c, 0, c.length);
                pcm = c;
            }
            normalize(pcm);
            File tmpDir = dstDir;
            String err = null;
            if (Build.VERSION.SDK_INT >= 29) {
                File o = new File(tmpDir, nameFor(stickerFile, "opus") + ".tmp.opus");
                try {
                    encode(pcm, o, true);
                    long ms = check(o);
                    File fin = new File(dstDir, nameFor(stickerFile, "opus"));
                    fin.delete();
                    if (!o.renameTo(fin)) { Store.writeFile(fin, Store.readFile(o)); o.delete(); }
                    return r.put("file", fin.getName()).put("ms", ms).put("fmt", "opus").put("bytes", fin.length());
                } catch (Exception e) {
                    err = "opus: " + e.getMessage();
                    o.delete();
                }
            }
            File o = new File(tmpDir, nameFor(stickerFile, "m4a") + ".tmp.m4a");
            try {
                encode(pcm, o, false);
                long ms = check(o);
                File fin = new File(dstDir, nameFor(stickerFile, "m4a"));
                fin.delete();
                if (!o.renameTo(fin)) { Store.writeFile(fin, Store.readFile(o)); o.delete(); }
                r.put("file", fin.getName()).put("ms", ms).put("fmt", "m4a").put("bytes", fin.length());
                if (err != null) r.put("note", err);
                return r;
            } catch (Exception e) {
                o.delete();
                throw new Exception((err != null ? err + "; " : "") + "aac: " + e.getMessage());
            }
        } catch (Exception e) {
            try { r.put("error", e.getMessage() == null ? "não consegui fazer o som" : e.getMessage()); } catch (Exception ignored) {}
            return r;
        }
    }

    /** Escreve PCM mono 16 bits num WAV. */
    static void writeWav(File f, short[] s, int n, int rate) throws IOException {
        FileOutputStream o = new FileOutputStream(f);
        try {
            ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            h.put(new byte[]{'R', 'I', 'F', 'F'}).putInt(36 + n * 2).put(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '})
             .putInt(16).putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16)
             .put(new byte[]{'d', 'a', 't', 'a'}).putInt(n * 2);
            o.write(h.array());
            ByteBuffer d = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < n; i++) d.putShort(s[i]);
            o.write(d.array());
        } finally {
            o.close();
        }
    }
}
