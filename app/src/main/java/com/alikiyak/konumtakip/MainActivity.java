package com.alikiyak.konumtakip;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ = 11;

    private static final int BG = Color.parseColor("#0D1416");
    private static final int CARD = Color.parseColor("#16222A");
    private static final int TEAL = Color.parseColor("#0B5D63");
    private static final int RED = Color.parseColor("#E4002B");
    private static final int TEXT = Color.parseColor("#ECEFF1");
    private static final int SUB = Color.parseColor("#90A4AE");

    private TextView stateTitle, stateSub;
    private Button toggle;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver statusRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { refresh(); }
    };
    private final Runnable ticker = new Runnable() {
        @Override public void run() { refresh(); ui.postDelayed(this, 15_000L); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(16));
        scroll.addView(root);

        TextView title = text("Konum Takip", 28, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        TextView sub = text("Bu telefonun konumunu dakikada bir, şifreli olarak paylaşır.", 15, SUB);
        sub.setPadding(0, dp(4), 0, dp(18));
        root.addView(sub);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(rounded(CARD, 18));
        stateTitle = text("", 20, TEXT);
        stateTitle.setTypeface(Typeface.DEFAULT_BOLD);
        stateSub = text("", 14, SUB);
        stateSub.setPadding(0, dp(4), 0, dp(14));
        card.addView(stateTitle);
        card.addView(stateSub);
        toggle = button("", TEAL);
        toggle.setOnClickListener(v -> onToggle());
        card.addView(toggle, full(56));
        root.addView(card);

        TextView h = text("İzleme linki", 17, TEXT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, dp(24), 0, dp(4));
        root.addView(h);
        root.addView(text("Bu linki izleyeceğin telefona gönder (iPhone olabilir). "
                + "Linki açan haritada bu telefonu canlı görür; linki kimseyle paylaşma.", 14, SUB));

        Button share = button("Linki paylaş", TEAL);
        share.setOnClickListener(v -> {
            Intent s = new Intent(Intent.ACTION_SEND);
            s.setType("text/plain");
            s.putExtra(Intent.EXTRA_TEXT, Config.viewerLink(this));
            startActivity(Intent.createChooser(s, "İzleme linkini gönder"));
        });
        LinearLayout.LayoutParams lp = full(52);
        lp.topMargin = dp(12);
        root.addView(share, lp);

        Button copy = button("Linki kopyala", CARD);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Konum linki", Config.viewerLink(this)));
            Toast.makeText(this, "Link kopyalandı", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams lp2 = full(52);
        lp2.topMargin = dp(8);
        root.addView(copy, lp2);

        Button reset = button("Yeni link oluştur (eskisi çalışmaz)", CARD);
        reset.setTextColor(Color.parseColor("#FF8A80"));
        reset.setOnClickListener(v -> {
            if (reset.getTag() == null) {
                reset.setTag("onay");
                reset.setText("Emin misin? Tekrar dokun");
                ui.postDelayed(() -> { reset.setTag(null); reset.setText("Yeni link oluştur (eskisi çalışmaz)"); }, 4000);
                return;
            }
            reset.setTag(null);
            reset.setText("Yeni link oluştur (eskisi çalışmaz)");
            boolean was = LocationService.running;
            if (was) stopService(new Intent(this, LocationService.class));
            Config.regenerate(this);
            if (was) ui.postDelayed(this::startTracking, 800);
            Toast.makeText(this, "Yeni link hazır, tekrar paylaş", Toast.LENGTH_LONG).show();
        });
        LinearLayout.LayoutParams lp3 = full(52);
        lp3.topMargin = dp(8);
        root.addView(reset, lp3);

        TextView tips = text("İpucu: Telefon uzun süre kesintisiz göndersin diye pil optimizasyonundan "
                + "muaf tutmanı isteyeceğim. Telefon yeniden başlarsa uygulamayı açıp \"Başlat\"a bir kez bas.", 13, SUB);
        tips.setPadding(0, dp(20), 0, 0);
        root.addView(tips);

        TextView credit = text("Yönetici: Ali Kıyak", 12, SUB);
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, dp(28), 0, dp(8));
        root.addView(credit);

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(LocationService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusRx, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(statusRx, f);
        ui.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(statusRx);
        ui.removeCallbacks(ticker);
    }

    private void onToggle() {
        if (LocationService.running) {
            stopService(new Intent(this, LocationService.class));
            Config.prefs(this).edit().putBoolean("enabled", false).apply();
            ui.postDelayed(this::refresh, 300);
        } else {
            List<String> need = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
                need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            }
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            if (need.isEmpty()) startTracking();
            else requestPermissions(need.toArray(new String[0]), REQ);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startTracking();
        } else {
            Toast.makeText(this, "Konum izni olmadan takip çalışmaz. Ayarlardan izin verebilirsin.",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        }
    }

    private void startTracking() {
        startForegroundService(new Intent(this, LocationService.class));
        Config.prefs(this).edit().putString("status", "Başlatılıyor…").apply();
        ui.postDelayed(this::refresh, 300);
        askBatteryExemption();
    }

    private void askBatteryExemption() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) { }
        }
    }

    private void refresh() {
        boolean on = LocationService.running;
        String status = Config.prefs(this).getString("status", "");
        long last = Config.prefs(this).getLong("lastSent", 0);
        if (on) {
            stateTitle.setText("● Paylaşım açık");
            stateTitle.setTextColor(Color.parseColor("#4DD0A1"));
            String ago = last == 0 ? "henüz gönderilmedi"
                    : "son gönderim " + agoText(System.currentTimeMillis() - last);
            stateSub.setText(status + " · " + ago);
            toggle.setText("Durdur");
            toggle.setBackground(rounded(RED, 14));
        } else {
            stateTitle.setText("Paylaşım kapalı");
            stateTitle.setTextColor(TEXT);
            stateSub.setText("Başlattığında konum dakikada bir gönderilir.");
            toggle.setText("Başlat");
            toggle.setBackground(rounded(TEAL, 14));
        }
    }

    private static String agoText(long ms) {
        long s = ms / 1000;
        if (s < 60) return "az önce";
        long m = s / 60;
        if (m < 60) return m + " dk önce";
        return (m / 60) + " sa " + (m % 60) + " dk önce";
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private Button button(String s, int bg) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setBackground(rounded(bg, 14));
        return b;
    }

    private LinearLayout.LayoutParams full(int hDp) {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(hDp));
    }

    private GradientDrawable rounded(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
