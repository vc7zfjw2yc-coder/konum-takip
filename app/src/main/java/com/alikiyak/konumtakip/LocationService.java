package com.alikiyak.konumtakip;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Base64;

import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class LocationService extends Service implements LocationListener {

    static final String ACTION_STOP = "com.alikiyak.konumtakip.STOP";
    static final String ACTION_STATUS = "com.alikiyak.konumtakip.STATUS";
    private static final String CHANNEL = "takip";
    private static final int NOTIF_ID = 7;

    static volatile boolean running = false;

    private LocationManager lm;
    private Location latest;
    private HandlerThread worker;
    private Handler workHandler;
    private final Handler main = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private final MqttClient[] clients = new MqttClient[Config.BROKERS.length];
    private final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean(false);

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            final Location loc = latest;
            // Önceki gönderim hâlâ sürüyorsa (yavaş bağlantı) üst üste binmesin
            if (busy.compareAndSet(false, true)) {
                workHandler.post(() -> {
                    try { publish(loc); } finally { busy.set(false); }
                });
            }
            main.postDelayed(this, Config.INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        worker = new HandlerThread("gonderici");
        worker.start();
        workHandler = new Handler(worker.getLooper());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            Config.prefs(this).edit().putBoolean("enabled", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;

        createChannel();
        Notification n = buildNotification("Konum paylaşılıyor · dakikada bir");
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Exception e) {
            // Android arka planda yeniden başlatmaya izin vermediyse: kullanıcı uygulamayı açıp başlatmalı
            setStatus("Durdu – uygulamayı açıp Başlat'a bas");
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        Config.prefs(this).edit().putBoolean("enabled", true).apply();

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KonumTakip::servis");
        wakeLock.acquire();

        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 30_000L, 0f, this, Looper.getMainLooper());
                Location g = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (g != null) latest = g;
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 30_000L, 0f, this, Looper.getMainLooper());
                Location nl = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                if (nl != null && (latest == null || nl.getTime() > latest.getTime())) latest = nl;
            }
        } catch (SecurityException e) {
            setStatus("Konum izni yok");
            stopSelf();
            return START_NOT_STICKY;
        }

        main.postDelayed(tick, 5_000L);
        return START_STICKY;
    }

    @Override
    public void onLocationChanged(Location loc) {
        // GPS varsa onu tercih et; ağ konumu sadece GPS eskiyse kullanılır
        if (latest == null
                || LocationManager.GPS_PROVIDER.equals(loc.getProvider())
                || loc.getTime() - latest.getTime() > 90_000L
                || loc.getAccuracy() <= latest.getAccuracy()) {
            latest = loc;
        }
    }

    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
    @Override public void onStatusChanged(String p, int s, android.os.Bundle b) { }

    /** İz listesine nokta ekler, tümünü şifreleyip kanala (son mesaj olarak) yayınlar. */
    private void publish(Location loc) {
        try {
            JSONArray pts;
            try {
                pts = new JSONArray(Config.prefs(this).getString("points", "[]"));
            } catch (Exception e) {
                pts = new JSONArray();
            }
            if (loc != null) {
                long t = loc.getTime() / 1000;
                boolean dup = pts.length() > 0 && pts.getJSONArray(pts.length() - 1).getLong(3) == t;
                if (!dup) {
                    JSONArray p = new JSONArray();
                    p.put(Math.round(loc.getLatitude() * 1e6) / 1e6);
                    p.put(Math.round(loc.getLongitude() * 1e6) / 1e6);
                    p.put(Math.round(loc.getAccuracy()));
                    p.put(t);
                    p.put(loc.hasSpeed() ? Math.round(loc.getSpeed() * 3.6) : -1);
                    pts.put(p);
                }
            }
            while (pts.length() > Config.MAX_POINTS) pts.remove(0);
            Config.prefs(this).edit().putString("points", pts.toString()).apply();

            JSONObject o = new JSONObject();
            o.put("p", pts);
            o.put("t", System.currentTimeMillis() / 1000);
            o.put("n", Build.MANUFACTURER + " " + Build.MODEL);
            Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int lvl = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int plug = bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                o.put("b", lvl >= 0 ? Math.round(lvl * 100f / scale) : -1);
                o.put("c", plug != 0);
            }
            o.put("g", loc == null ? 0 : 1);

            byte[] payload = encrypt(o.toString().getBytes(StandardCharsets.UTF_8));

            // Her sunucuya ayrı ayrı gönder; en az biri başarılıysa izleme sayfası konumu alır
            StringBuilder ok = new StringBuilder();
            String lastErr = null;
            for (int i = 0; i < Config.BROKERS.length; i++) {
                String err = sendTo(i, payload);
                if (err == null) {
                    if (ok.length() > 0) ok.append(", ");
                    ok.append(Config.BROKER_NAMES[i]);
                } else {
                    lastErr = Config.BROKER_NAMES[i] + ": " + err;
                }
            }

            if (ok.length() > 0) {
                long now = System.currentTimeMillis();
                Config.prefs(this).edit().putLong("lastSent", now).apply();
                setStatus((loc == null ? "Gönderildi, GPS konum arıyor" : "Gönderildi") + " (" + ok + ")");
                updateNotification("Konum paylaşılıyor · son gönderim "
                        + android.text.format.DateFormat.format("HH:mm", now));
            } else {
                setStatus("Hiçbir sunucuya ulaşılamadı. " + (lastErr == null ? "" : lastErr));
            }
        } catch (Exception e) {
            setStatus("Hata: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    /** Bir sunucuya gönderir; başarılıysa null, değilse kısa hata metni döner. */
    private String sendTo(int i, byte[] payload) {
        MqttClient c = clients[i];
        if (c != null && c.isConnected()) {
            try {
                publishOn(c, payload);
                return null;
            } catch (Exception e) {
                closeQuietly(i);
            }
        }
        String err = null;
        for (String uri : Config.BROKERS[i]) {
            MqttClient nc = null;
            try {
                nc = new MqttClient(uri, "aktk-" + Long.toHexString(System.nanoTime()), new MemoryPersistence());
                MqttConnectOptions opt = new MqttConnectOptions();
                opt.setCleanSession(true);
                opt.setConnectionTimeout(10);
                opt.setKeepAliveInterval(120);
                nc.setTimeToWait(10_000L);
                nc.connect(opt);
                publishOn(nc, payload);
                clients[i] = nc;
                return null;
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                if (nc != null) {
                    try { nc.close(); } catch (Exception ignored) { }
                }
            }
        }
        return err;
    }

    private void publishOn(MqttClient c, byte[] payload) throws Exception {
        MqttMessage m = new MqttMessage(payload);
        m.setQos(1);
        m.setRetained(true);
        c.publish(Config.topic(this), m);
    }

    private void closeQuietly(int i) {
        MqttClient c = clients[i];
        clients[i] = null;
        if (c == null) return;
        try { if (c.isConnected()) c.disconnectForcibly(1000L, 1000L); } catch (Exception ignored) { }
        try { c.close(); } catch (Exception ignored) { }
    }

    private byte[] encrypt(byte[] plain) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Config.key(this), "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain);
        byte[] all = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(ct, 0, all, iv.length, ct.length);
        return Base64.encode(all, Base64.NO_WRAP);
    }

    private void setStatus(String s) {
        Config.prefs(this).edit().putString("status", s).apply();
        sendBroadcast(new Intent(ACTION_STATUS).setPackage(getPackageName()));
    }

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Konum paylaşımı",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Konum paylaşılırken görünen bildirim");
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private Notification buildNotification(String text) {
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), fl);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, LocationService.class).setAction(ACTION_STOP), fl);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Konum Takip açık")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Durdur", stop).build())
                .build();
    }

    private void updateNotification(String text) {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, buildNotification(text));
    }

    @Override
    public void onDestroy() {
        running = false;
        main.removeCallbacks(tick);
        if (lm != null) lm.removeUpdates(this);
        workHandler.post(() -> {
            for (int i = 0; i < clients.length; i++) closeQuietly(i);
        });
        worker.quitSafely();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        setStatus("Durduruldu");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
