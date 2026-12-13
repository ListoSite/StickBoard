package com.josejunior.sticktag;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/** O teclado de stickers: lê o que já escreveste e sugere stickers para enviar. */
public class KeyboardService extends InputMethodService {
    static KeyboardService inst;
    boolean inputOn = false;
    /** O motor dos especiais deixou este teclado aberto entre envios seguidos. */
    boolean engineHolding = false;
    /** O que o teclado/bolha decidiu sobre apagar o texto ao mandar o próximo sticker (null = como antes: apaga). */
    static volatile Boolean deleteHint = null;
    /** Altura do ecrã "A enviar…" (a do teclado anterior); 0 = teclado normal. */
    int busyH = 0;
    String busyLabel = null;
    WebView web;
    FrameLayout box;
    final Handler ui = new Handler(Looper.getMainLooper());
    boolean pageReady = false;
    String pendingOpen = null;

    final Runnable textChanged = new Runnable() {
        @Override public void run() { js("onText", JSONObject.quote(currentText()) + "," + JSONObject.quote(BubbleService.keptFor(curPkg()))); }
    };

    @Override public void onCreate() { super.onCreate(); inst = this; AutoBackup.maybeRun(this); }

    @Override public void onDestroy() { if (inst == this) inst = null; super.onDestroy(); }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        inputOn = true;
        handlePending();
    }

    @Override
    public void onFinishInput() { super.onFinishInput(); inputOn = false; }

    boolean isCurrentIme() {
        String cur = android.provider.Settings.Secure.getString(getContentResolver(), "default_input_method");
        android.content.ComponentName me = new android.content.ComponentName(this, KeyboardService.class);
        return cur != null && (cur.equals(me.flattenToShortString()) || cur.equals(me.flattenToString()));
    }

    /** Dá para enviar já, sem trocar de teclado? */
    boolean canDirect(String pkg) {
        EditorInfo info = getCurrentInputEditorInfo();
        return inputOn && isCurrentIme() && getCurrentInputConnection() != null && info != null
                && pkg != null && pkg.equals(info.packageName) && chooseMime(info) != null;
    }

    /** Pedido da bolha ou do motor dos especiais: envia e (se veio da bolha) volta ao teclado anterior. */
    void handlePending() {
        final Pending.Req r = Pending.take();
        if (r == null) return;
        // ecrã "A enviar…" com a altura do teclado anterior, para a conversa não saltar
        busyH = r.height; busyLabel = r.label == null ? "A enviar…" : r.label;
        applyHeight();
        js("onBusy", JSONObject.quote(busyLabel));
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (r.engine) { runBatch(r.items, true, r.gen); return; }
                if (r.special != null) sendSpecialFirst(r.special);
                else if (!r.items.isEmpty()) sendSticker(r.items.get(0).pack, r.items.get(0).file, false);
                ui.postDelayed(new Runnable() { @Override public void run() { switchBack(); } }, 450);
            }
        }, 250);
    }

    /** Envia uma série de stickers com as esperas pedidas (motor dos especiais). */
    void runBatch(final java.util.List<Pending.Item> items, final boolean back, final int gen) {
        final boolean[] failed = {false};
        long t = 0;
        for (int i = 0; i < items.size(); i++) {
            final Pending.Item it = items.get(i);
            final boolean last = i == items.size() - 1;
            t += it.gap;
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (failed[0]) return;
                    if (Specials.run == null || Specials.run.gen != gen) { failed[0] = true; if (back) switchBack(); return; }
                    int m = sendSticker(it.pack, it.file, true);
                    if (m != 1) {
                        failed[0] = true;
                        Specials.batchDone(gen, false);
                        if (back) ui.postDelayed(new Runnable() { @Override public void run() { switchBack(); } }, 300);
                        return;
                    }
                    if (last) {
                        Specials.batchDone(gen, true);
                        if (!back) return;
                        // se o próximo sticker vem já a seguir, fica aberto (sem piscar)
                        Specials.Run run = Specials.run;
                        if (run != null && run.gen == gen && run.busy && run.nextGap <= 8000) { engineHolding = true; return; }
                        engineHolding = false;
                        ui.postDelayed(new Runnable() { @Override public void run() { switchBack(); } }, 450);
                    }
                }
            }, t);
        }
    }

    /** Envia o 1.º sticker de um especial e põe-no a correr. */
    void sendSpecialFirst(String id) {
        JSONObject d = Specials.find(this, id);
        JSONObject f = d == null ? null : d.optJSONObject("first");
        if (f == null) { js("onSent", "{\"ok\":false,\"error\":\"especial não encontrado\"}"); return; }
        int m = sendSticker(f.optString("p"), f.optString("f"), false, id);
        if (m == 2) android.widget.Toast.makeText(this, "⚡ Os especiais só funcionam em apps que aceitam stickers do teclado (ex.: WhatsApp)", android.widget.Toast.LENGTH_LONG).show();
    }

    int targetHeight() { return busyH > 0 ? busyH : dp(heightDp()); }

    void applyHeight() {
        if (web == null) return;
        ViewGroup.LayoutParams lp = web.getLayoutParams();
        int h = targetHeight();
        if (lp != null && lp.height != h) { lp.height = h; web.setLayoutParams(lp); }
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    int heightDp() {
        String h = Store.load(this).optString("kbHeight", "m");
        if (h.equals("s")) return 250;
        if (h.equals("l")) return 380;
        if (h.equals("xl")) return 460;
        return 310;
    }

    @Override
    public View onCreateInputView() {
        if (web == null) {
            web = new WebView(this);
            web.setBackgroundColor(Color.parseColor("#0E1014"));
            WebSettings s = web.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setAllowFileAccess(false);
            s.setTextZoom(100);
            web.setOverScrollMode(View.OVER_SCROLL_NEVER);
            web.setWebViewClient(new WebViewClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebView view, String url) { return Web.serve(KeyboardService.this, url); }
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, String url) { return true; }
                @Override
                public void onPageFinished(WebView view, String url) {
                    pageReady = true;
                    if (pendingOpen != null) { js("onOpen", pendingOpen); pendingOpen = null; }
                }
            });
            web.addJavascriptInterface(new Bridge(), "KB");
            web.loadUrl(Web.HOST + "kb.html");
            box = new FrameLayout(this);
        }
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        box.removeAllViews();
        box.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, targetHeight()));
        return box;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        // pedido vindo da bolha: envia já e volta ao teclado anterior
        handlePending();
        final BubbleService bs = BubbleService.inst;
        if (bs != null) bs.ui.postDelayed(new Runnable() { @Override public void run() { bs.readChat(); } }, 300);
        applyHeight();
        try {
            JSONObject o = new JSONObject();
            o.put("text", currentText());
            o.put("kept", BubbleService.keptFor(curPkg()));
            o.put("app", info != null && info.packageName != null ? info.packageName : "");
            o.put("direct", chooseMime(info) != null);
            if (busyLabel != null) o.put("busy", busyLabel);
            o.put("chat", new org.json.JSONArray(Vibe.chat(curPkg())));
            o.put("ask", Vibe.get());
            String payload = o.toString();
            if (pageReady) js("onOpen", payload); else pendingOpen = payload;
        } catch (Exception ignored) {}
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd, int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        ui.removeCallbacks(textChanged);
        ui.postDelayed(textChanged, 250);
    }

    @Override
    public boolean onEvaluateFullscreenMode() { return false; }

    void js(final String fn, final String arg) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (web != null) web.evaluateJavascript("window.KBApp&&KBApp." + fn + "(" + arg + ")", null);
            }
        });
    }

    String curPkg() { EditorInfo i = getCurrentInputEditorInfo(); return i == null || i.packageName == null ? "" : i.packageName; }

    String currentText() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return "";
        CharSequence t = ic.getTextBeforeCursor(600, 0);
        return t == null ? "" : t.toString();
    }

    static String[] contentMimes(EditorInfo info) {
        if (info == null || Build.VERSION.SDK_INT < 25) return null;
        try { return (String[]) EditorInfo.class.getField("contentMimeTypes").get(info); } catch (Exception e) { return null; }
    }

    /** Apps onde um WebP vira sticker a sério (Telegram trata qualquer WebP como sticker). */
    static final java.util.Set<String> WEBP_APPS = new java.util.HashSet<String>(java.util.Arrays.asList(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus",
        "org.thunderdog.challegram", "tw.nekomimi.nekogram", "nekox.messenger", "org.telegram.mdgram", "it.owlgram.android",
        "org.thoughtcrime.securesms", "com.discord"));

    static boolean accepts(String[] m, String type) {
        if (m == null) return false;
        for (String x : m) if (ClipDescription.compareMimeTypes(type, x)) return true;
        return false;
    }

    /**
     * Formato a usar nesta app: "wasticker", "webp", "png", "gif", ou null (a app não aceita imagens do teclado).
     * want = escolha da pessoa para esta app ("auto" por defeito).
     */
    static String chooseFormat(String[] m, String pkg, boolean animated, String want) {
        if (m == null || m.length == 0) return null;
        for (String x : m) if ("image/webp.wasticker".equals(x)) return "wasticker";
        boolean webp = accepts(m, "image/webp"), png = accepts(m, "image/png"), gif = accepts(m, "image/gif");
        if ("webp".equals(want) && webp) return "webp";
        if ("png".equals(want) && png) return "png";
        if ("gif".equals(want) && gif) return "gif";
        if (webp && pkg != null && WEBP_APPS.contains(pkg)) return "webp";
        if (animated && gif) return "gif";
        if (png) return "png";
        if (gif) return "gif";
        if (webp) return "webp";
        return null;
    }

    /** Converte (uma vez, fica em cache) o sticker para PNG ou GIF, com fundo opcional. */
    Uri convert(File f, String packId, String file, String fmt, int bg) throws Exception {
        String name = (packId + "_" + file).replaceAll("[^A-Za-z0-9_.-]", "_") + "_" + f.lastModified() + "_" + Integer.toHexString(bg) + (fmt.equals("gif") ? ".gif" : ".png");
        File out = new File(ShareProvider.cacheDir(this), name);
        if (!out.exists()) {
            byte[] b = Store.readFile(f);
            if (fmt.equals("gif")) {
                java.util.List<Gif.Frame> fr = Gif.frames(b, 320, 60);
                if (fr.isEmpty()) throw new Exception("sem quadros");
                byte[] g = Gif.encode(fr, bg);
                for (Gif.Frame x : fr) x.bmp.recycle();
                Store.writeFile(out, g);
            } else {
                Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
                if (bm == null) throw new Exception("não consegui ler a imagem");
                bm = Gif.withBackground(bm, bg);
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.PNG, 100, o);
                Store.writeFile(out, o.toByteArray());
            }
        }
        return ShareProvider.cacheUri(this, name);
    }

    /** Guarda o que cada app aceita e como foi o último envio (para o ecrã «Enviar noutras apps»). */
    void logApp(String pkg, String[] m, String how) {
        if (pkg == null || pkg.equals(getPackageName())) return;
        try {
            StringBuilder sb = new StringBuilder();
            if (m != null) for (String x : m) { if (sb.length() > 0) sb.append(','); sb.append(x); }
            Store.logApp(this, pkg, sb.toString(), how);
        } catch (Exception ignored) {}
    }

    /** Que tipo de imagem a app aceita diretamente do teclado (null = não aceita). */
    static String chooseMime(EditorInfo info) {
        String[] m = contentMimes(info);
        if (m == null || m.length == 0) return null;
        for (String x : m) if ("image/webp.wasticker".equals(x)) return x;
        String[] prefs = {"image/webp", "image/png", "image/gif"};
        for (String p : prefs) for (String x : m) if (ClipDescription.compareMimeTypes(p, x)) return p;
        return null;
    }

    /** commitContent por reflexão (API 25+). */
    static boolean commit(InputConnection ic, Uri uri, String mime) {
        try {
            Class<?> cls = Class.forName("android.view.inputmethod.InputContentInfo");
            Constructor<?> ctor = cls.getConstructor(Uri.class, ClipDescription.class, Uri.class);
            Object content = ctor.newInstance(uri, new ClipDescription("sticker", new String[]{mime}), null);
            Method m = InputConnection.class.getMethod("commitContent", cls, int.class, Bundle.class);
            return (Boolean) m.invoke(ic, content, 1 /* INPUT_CONTENT_GRANT_READ_URI_PERMISSION */, null);
        } catch (Exception e) { return false; }
    }

    /** Envia um sticker. Devolve 1 = enviado direto, 2 = pela partilha, 0 = falhou. engine = enviado pelo motor dos especiais. */
    int sendSticker(String packId, String file, boolean engine) { return sendSticker(packId, file, engine, null); }

    /** special = id do especial a começar; null = começa sozinho se este sticker for o 1.º de algum especial. */
    int sendSticker(String packId, String file, boolean engine, String special) {
        String result;
        int mode = 0;
        try {
            File f = new File(Store.root(this), "packs/" + packId + "/" + file);
            if (!f.exists()) { if (!engine) js("onSent", "{\"ok\":false,\"error\":\"ficheiro não encontrado\"}"); return 0; }
            EditorInfo info = getCurrentInputEditorInfo();
            InputConnection ic = getCurrentInputConnection();
            String pkg = info != null ? info.packageName : null;
            String[] mimes = contentMimes(info);
            // o que a pessoa escolheu para esta app (formato e fundo)
            JSONObject pref = Store.load(this).optJSONObject("appSend");
            JSONObject ap = pref != null && pkg != null ? pref.optJSONObject(pkg) : null;
            String want = ap != null ? ap.optString("fmt", "auto") : "auto";
            String bgName = ap != null ? ap.optString("bg", "none") : "none";
            int bg = "white".equals(bgName) ? 0xFFFFFFFF : "black".equals(bgName) ? 0xFF000000 : 0;
            boolean animated = false;
            try { Webp.Info wi = Webp.info(Store.readFile(f)); animated = wi != null && wi.animated; } catch (Exception ignored) {}
            String fmt = "share".equals(want) ? null : chooseFormat(mimes, pkg, animated, want);
            Uri uri = ShareProvider.uriFor(this, packId, file);
            String mime = null;
            // 7.1 (teste): sticker com som num pack do WhatsApp → manda pelo endereço do pack (o mesmo que o WhatsApp
            // usa para ler o pack), para ver se o WhatsApp junta o som. Se não aceitar, volta ao envio normal.
            Uri packUri = null;
            JSONObject allData = "wasticker".equals(fmt) ? Store.load(this) : null;
            if (allData != null && allData.optBoolean("kbSoundPack", true)) {
                JSONObject pk = Store.findPack(allData, packId);
                JSONObject st = pk == null ? null : Store.findSticker(pk, file);
                if (pk != null && st != null && !Store.isKb(pk) && Store.soundOf(this, pk, st) != null)
                    packUri = Uri.parse("content://" + Store.authority(this) + "/stickers_asset/" + packId + "/" + file);
            }
            if ("wasticker".equals(fmt)) mime = "image/webp.wasticker";
            else if ("webp".equals(fmt)) mime = "image/webp";
            else if ("png".equals(fmt) || "gif".equals(fmt)) {
                try { uri = convert(f, packId, file, fmt, bg); mime = "image/" + fmt; }
                catch (Exception e) { mime = accepts(mimes, "image/webp") ? "image/webp" : null; }
            }
            // para a partilha (apps que não aceitam do teclado): GIF se for animado, PNG se não (o WebP só onde vira sticker)
            Uri shareUri = uri;
            String shareMime = mime != null ? mime.replace(".wasticker", "") : "image/webp";
            if (mime == null && (pkg == null || !WEBP_APPS.contains(pkg))) {
                try { String sf = animated ? "gif" : "png"; shareUri = convert(f, packId, file, sf, bg); shareMime = "image/" + sf; } catch (Exception ignored) {}
            }
            boolean ok = false, viaPack = false;
            if (mime != null && ic != null && Build.VERSION.SDK_INT >= 25) {
                if (packUri != null) { ok = commit(ic, packUri, mime); viaPack = ok; }
                if (!ok) ok = commit(ic, uri, mime);
            }
            if (engine) return ok ? 1 : 0;
            logApp(pkg, mimes, ok ? "direct:" + fmt + (viaPack ? "+pack" : "") : "share:" + shareMime.replace("image/", ""));
            if (ok) {
                Boolean dh = deleteHint; deleteHint = null;
                if (Store.load(this).optBoolean("kbDelete", true) && (dh == null || dh)) deleteAllBefore();
                result = "{\"ok\":true,\"mode\":\"direct\",\"fmt\":\"" + fmt + "\",\"viaPack\":" + viaPack + "}";
                mode = 1;
            } else {
                Intent it = new Intent(Intent.ACTION_SEND);
                it.setType(shareMime);
                it.putExtra(Intent.EXTRA_STREAM, shareUri);
                it.setClipData(ClipData.newRawUri("sticker", shareUri));
                it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                boolean started = false;
                if (pkg != null) {
                    try { Intent t = new Intent(it); t.setPackage(pkg); startActivity(t); started = true; } catch (Exception ignored) {}
                }
                if (!started) {
                    Intent ch = Intent.createChooser(it, "Enviar sticker");
                    ch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(ch);
                }
                result = "{\"ok\":true,\"mode\":\"share\"}";
                mode = 2;
            }
            Specials.onUserSent();
            if (mode == 1) {
                String sp = special != null ? special : Specials.findByFirst(this, packId, file);
                if (sp != null) Specials.start(this, sp, info != null ? info.packageName : "");
            }
        } catch (Exception e) {
            result = "{\"ok\":false,\"error\":\"não consegui enviar\"}";
            if (engine) return 0;
        }
        js("onSent", result);
        return mode;
    }

    void deleteAllBefore() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence t = ic.getTextBeforeCursor(2000, 0);
        if (t != null && t.length() > 0) ic.deleteSurroundingText(t.length(), 0);
    }

    void switchBack() {
        engineHolding = false;
        busyH = 0; busyLabel = null;
        js("onBusy", "null");
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                Method m = InputMethodService.class.getMethod("switchToPreviousInputMethod");
                Object r = m.invoke(this);
                if (r instanceof Boolean && (Boolean) r) return;
            } else {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                IBinder token = getWindow().getWindow().getAttributes().token;
                if (imm.switchToLastInputMethod(token)) return;
            }
        } catch (Exception ignored) {}
        showPicker();
    }

    void showPicker() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.showInputMethodPicker();
    }

    final class Bridge {
        @JavascriptInterface public String getData() { return Store.load(KeyboardService.this).toString(); }
        @JavascriptInterface public String getText() { return currentText(); }

        @JavascriptInterface public void send(final String packId, final String file) {
            ui.post(new Runnable() { @Override public void run() { sendSticker(packId, file, false); } });
        }

        @JavascriptInterface public void sendSpecial(final String id) {
            ui.post(new Runnable() { @Override public void run() { sendSpecialFirst(id); } });
        }

        @JavascriptInterface public void cancelSpecial() {
            ui.post(new Runnable() { @Override public void run() { Specials.cancel("cancelaste"); } });
        }

        @JavascriptInterface public String specialState() { return Specials.state(); }

        /** Toque no ecrã "A enviar…": cancela o especial e volta ao teclado anterior. */
        @JavascriptInterface public void busyTap() {
            ui.post(new Runnable() { @Override public void run() { if (Specials.run != null) Specials.cancel("cancelaste"); switchBack(); } });
        }

        @JavascriptInterface public void back() {
            ui.post(new Runnable() { @Override public void run() { switchBack(); } });
        }

        @JavascriptInterface public void picker() {
            ui.post(new Runnable() { @Override public void run() { showPicker(); } });
        }

        @JavascriptInterface public void backspace() {
            ui.post(new Runnable() {
                @Override public void run() {
                    InputConnection ic = getCurrentInputConnection();
                    if (ic != null) ic.deleteSurroundingText(1, 0);
                }
            });
        }

        @JavascriptInterface public void clearText() {
            ui.post(new Runnable() { @Override public void run() { deleteAllBefore(); } });
        }

        @JavascriptInterface public void openApp() {
            ui.post(new Runnable() {
                @Override public void run() {
                    Intent it = new Intent(KeyboardService.this, MainActivity.class);
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(it);
                }
            });
        }

        @JavascriptInterface public String setFav(String packId, String file, boolean on) {
            String d = Store.setFlag(KeyboardService.this, packId, file, "fav", on);
            return d == null ? "{}" : d;
        }

        @JavascriptInterface public void learn(String packId, String file, String wordsJson) {
            try { Store.learn(KeyboardService.this, packId, file, new JSONArray(wordsJson)); } catch (Exception ignored) {}
        }

        /** Aprender com contexto: palavras + os stickers que estavam à frente e não escolheste. */
        /** Aprender com o contexto todo: palavras (com força), os que estavam à frente e o tema/forma da mensagem. */
        @JavascriptInterface public void learn3(String packId, String file, String wordsJson, String skippedJson, String ctxJson) {
            try { Store.learn(KeyboardService.this, packId, file, new JSONArray(wordsJson), skippedJson == null ? null : new JSONArray(skippedJson), ctxJson == null ? null : new org.json.JSONObject(ctxJson)); } catch (Exception ignored) {}
        }

        /* ---- ambiente da conversa (as mensagens vêm da bolha) ---- */
        @JavascriptInterface public String getChat() { return Vibe.chat(curPkg()); }
        @JavascriptInterface public String getAsk() { return Vibe.get(); }
        @JavascriptInterface public void askVibe(String json) { Vibe.ask(json); }
        @JavascriptInterface public void skipAsk() { Vibe.clear(); }
        @JavascriptInterface public String learnVibe(String packId, String file, String vibe, String wordsJson, double weight) {
            org.json.JSONArray w = null;
            try { w = wordsJson == null ? null : new org.json.JSONArray(wordsJson); } catch (Exception ignored) {}
            String r = Store.learnVibe(KeyboardService.this, packId, file, vibe, w, weight);
            if (weight >= 1) Vibe.clear();
            return r == null ? "" : r;
        }

        /** Ao mandar o próximo sticker: apagar o que está escrito? (só 1 palavra ou exatamente uma palavra do sticker) */
        @JavascriptInterface public void forgetKept() { BubbleService.forgetKept(); }
        @JavascriptInterface public String getKept() { return BubbleService.keptFor(curPkg()); }

        @JavascriptInterface public void deleteHint(boolean del) { KeyboardService.deleteHint = del ? Boolean.TRUE : Boolean.FALSE; }

        @JavascriptInterface public void learn2(String packId, String file, String wordsJson, String skippedJson) {
            try { Store.learn(KeyboardService.this, packId, file, new JSONArray(wordsJson), skippedJson == null ? null : new JSONArray(skippedJson)); } catch (Exception ignored) {}
        }

        @JavascriptInterface public String addWords(String packId, String file, String wordsJson) {
            try { String d = Store.addWords(KeyboardService.this, packId, file, new JSONArray(wordsJson)); return d == null ? "{}" : d; }
            catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface public void saveToGallery(final String packId, final String file) {
            new Thread(new Runnable() {
                @Override public void run() {
                    String e = Gallery.save(KeyboardService.this, packId, file);
                    js("onSaved", e == null ? "{\"ok\":true}" : "{\"ok\":false,\"error\":" + JSONObject.quote(e) + "}");
                }
            }).start();
        }

        @JavascriptInterface public void setOption(String key, boolean value) {
            synchronized (Store.LOCK) {
                try {
                    JSONObject d = Store.load(KeyboardService.this);
                    d.put(key, value);
                    Store.save(KeyboardService.this, d);
                } catch (Exception ignored) {}
            }
        }
    }
}
