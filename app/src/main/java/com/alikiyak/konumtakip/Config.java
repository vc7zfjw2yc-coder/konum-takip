package com.alikiyak.konumtakip;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.security.SecureRandom;

/** Gizli kanal adı ve şifreleme anahtarı. İlk açılışta rastgele üretilir, telefonda saklanır. */
final class Config {

    static final String BROKER = "ssl://broker.hivemq.com:8883";
    static final String VIEWER_BASE = "https://raw.githack.com/vc7zfjw2yc-coder/konum-takip/main/docs/index.html";
    static final long INTERVAL_MS = 60_000L;   // dakikada bir
    static final int MAX_POINTS = 180;          // son 3 saatlik iz

    private static final String PREFS = "konum";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String topic(Context c) {
        ensure(c);
        return "aktk/" + prefs(c).getString("topic", "");
    }

    static byte[] key(Context c) {
        ensure(c);
        return Base64.decode(prefs(c).getString("key", ""), Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    static String viewerLink(Context c) {
        ensure(c);
        SharedPreferences p = prefs(c);
        return VIEWER_BASE + "#t=" + p.getString("topic", "") + "&k=" + p.getString("key", "");
    }

    /** Yeni kanal + anahtar üretir; eski izleme linki artık çalışmaz. */
    static void regenerate(Context c) {
        SecureRandom r = new SecureRandom();
        byte[] t = new byte[12];
        byte[] k = new byte[32];
        r.nextBytes(t);
        r.nextBytes(k);
        StringBuilder hex = new StringBuilder();
        for (byte b : t) hex.append(String.format("%02x", b));
        prefs(c).edit()
                .putString("topic", hex.toString())
                .putString("key", Base64.encodeToString(k, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING))
                .remove("points")
                .apply();
    }

    private static void ensure(Context c) {
        if (!prefs(c).contains("topic")) regenerate(c);
    }

    private Config() { }
}
