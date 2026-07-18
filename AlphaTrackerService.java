package com.alphakorner.tracker;

/**
 * ALPHA-TRACKER — Service de localisation natif autonome
 * @ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg
 *
 * POURQUOI CE SERVICE EXISTE
 * --------------------------
 * Le plugin Capacitor background-geolocation vit DANS la WebView.
 * Si l'utilisateur (ou l'enfant) balaie l'app depuis le multitâche,
 * la WebView meurt → le tracking s'arrête.
 *
 * Ce service est un Foreground Service Android pur : il ne dépend
 * ni de la WebView, ni de Capacitor, ni de JavaScript. Il survit au
 * swipe, au reboot (via BootReceiver) et à Doze.
 *
 * SOUVERAINETÉ
 * ------------
 * Utilise android.location.LocationManager (AOSP pur), PAS
 * FusedLocationProvider (qui dépend de Google Play Services).
 * Transmission via HttpURLConnection direct vers l'API REST Supabase.
 * Aucune dépendance Google.
 */

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AlphaTrackerService extends Service implements LocationListener {

    /* ═══════════════════════════════════════════════════════════
       CONFIGURATION — miroir de src/tracker.ts
       ═══════════════════════════════════════════════════════════ */

    private static final String TAG = "AlphaTracker";

    private static final String ENDPOINT =
        "https://uvjlrlbymzkogvsfrzdi.supabase.co/rest/v1/alpha_tracker_points";
    private static final String API_KEY =
        "sb_publishable_CIsER_ksjunmYC73dq3VPg_0lQjUvCL";

    /** Intervalle minimal entre deux relevés GPS (ms) */
    private static final long MIN_TIME_MS = 60_000L;
    /** Distance minimale avant un nouveau relevé (m) */
    private static final float MIN_DISTANCE_M = 30f;

    /** Nombre de points accumulés avant envoi réseau (économie batterie) */
    private static final int BATCH_SIZE = 5;
    /** Taille max de la file hors-ligne (anti-saturation mémoire) */
    private static final int QUEUE_MAX = 500;

    private static final String CHANNEL_ID = "alpha_tracker_channel";
    private static final int NOTIF_ID = 4271;
    private static final String PREFS = "alpha_tracker_prefs";

    /* ═══════════════════════════════════════════════════════════
       ÉTAT
       ═══════════════════════════════════════════════════════════ */

    private LocationManager locationManager;
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private ExecutorService network;
    private String deviceId;
    private SimpleDateFormat iso;

    /* ═══════════════════════════════════════════════════════════
       CYCLE DE VIE
       ═══════════════════════════════════════════════════════════ */

    @Override
    public void onCreate() {
        super.onCreate();

        network = Executors.newSingleThreadExecutor();

        iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));

        deviceId = resolveDeviceId();

        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification("Localisation active"));

        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        requestUpdates();

        Log.i(TAG, "Service démarré · device=" + deviceId);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // START_STICKY : si Android tue le process (mémoire basse),
        // le système RECRÉE le service automatiquement.
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        // Dernier flush avant extinction
        flush();
        if (locationManager != null) {
            try { locationManager.removeUpdates(this); } catch (SecurityException ignored) {}
        }
        if (network != null) network.shutdown();
        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // L'utilisateur a balayé l'app dans le multitâche.
        // On programme une relance immédiate du service.
        Intent restart = new Intent(getApplicationContext(), AlphaTrackerService.class);
        restart.setPackage(getPackageName());
        PendingIntent pi = PendingIntent.getService(
            this, 1, restart,
            PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE
        );
        android.app.AlarmManager am =
            (android.app.AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.set(android.app.AlarmManager.ELAPSED_REALTIME,
                   android.os.SystemClock.elapsedRealtime() + 1000, pi);
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /* ═══════════════════════════════════════════════════════════
       GÉOLOCALISATION
       ═══════════════════════════════════════════════════════════ */

    private void requestUpdates() {
        try {
            // GPS = précis. NETWORK = fallback intérieur / économie batterie.
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, MIN_TIME_MS, MIN_DISTANCE_M, this);
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, MIN_TIME_MS, MIN_DISTANCE_M, this);
            }
        } catch (SecurityException e) {
            Log.e(TAG, "Permission localisation manquante", e);
        }
    }

    @Override
    public void onLocationChanged(Location loc) {
        if (loc == null) return;

        String json = "{"
            + "\"device_id\":\"" + deviceId + "\","
            + "\"lat\":" + loc.getLatitude() + ","
            + "\"lng\":" + loc.getLongitude() + ","
            + "\"accuracy\":" + (loc.hasAccuracy() ? loc.getAccuracy() : 0) + ","
            + "\"speed\":" + (loc.hasSpeed() ? loc.getSpeed() : 0) + ","
            + "\"altitude\":" + (loc.hasAltitude() ? loc.getAltitude() : 0) + ","
            + "\"recorded_at\":\"" + iso.format(new Date(loc.getTime())) + "\""
            + "}";

        synchronized (queue) {
            if (queue.size() >= QUEUE_MAX) queue.pollFirst(); // on jette le plus vieux
            queue.addLast(json);
            if (queue.size() >= BATCH_SIZE) flush();
        }

        updateNotification("Dernier point : " + shortTime(loc.getTime()));
    }

    // Callbacks legacy requis sur les anciennes API
    @Override public void onStatusChanged(String p, int s, Bundle e) {}
    @Override public void onProviderEnabled(String p) {}
    @Override public void onProviderDisabled(String p) {}

    /* ═══════════════════════════════════════════════════════════
       TRANSMISSION HTTPS → SUPABASE REST
       ═══════════════════════════════════════════════════════════ */

    private void flush() {
        final String payload;
        synchronized (queue) {
            if (queue.isEmpty()) return;
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (String p : queue) {
                if (!first) sb.append(",");
                sb.append(p);
                first = false;
            }
            sb.append("]");
            payload = sb.toString();
        }

        network.execute(() -> {
            boolean ok = post(payload);
            if (ok) {
                synchronized (queue) { queue.clear(); }
            }
            // Si échec : la file reste intacte, renvoi au prochain point.
        });
    }

    private boolean post(String jsonArray) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(ENDPOINT);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("apikey", API_KEY);
            conn.setRequestProperty("Authorization", "Bearer " + API_KEY);
            conn.setRequestProperty("Prefer", "return=minimal");

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonArray.getBytes("UTF-8"));
            }

            int code = conn.getResponseCode();
            Log.i(TAG, "POST → HTTP " + code);
            return code >= 200 && code < 300;
        } catch (Exception e) {
            Log.w(TAG, "Échec réseau (points conservés en file)", e);
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /* ═══════════════════════════════════════════════════════════
       NOTIFICATION (obligatoire + transparence enfant)
       ═══════════════════════════════════════════════════════════ */

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "Suivi Alpha Tracker",
                NotificationManager.IMPORTANCE_LOW  // silencieux, non intrusif
            );
            ch.setDescription("Partage de position avec les parents");
            ch.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pi = PendingIntent.getActivity(
            this, 0, open, PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);

        return b.setContentTitle("Alpha Tracker")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(pi)
                .setOngoing(true)   // non balayable
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
    }

    /* ═══════════════════════════════════════════════════════════
       UTILITAIRES
       ═══════════════════════════════════════════════════════════ */

    /** ID stable, généré localement. Aucun IMEI, aucun identifiant publicitaire. */
    private String resolveDeviceId() {
        SharedPreferences sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String id = sp.getString("device_id", null);
        if (id == null) {
            id = "dev_" + UUID.randomUUID().toString();
            sp.edit().putString("device_id", id).apply();
        }
        return id;
    }

    private String shortTime(long ms) {
        return new SimpleDateFormat("HH:mm", Locale.FRANCE).format(new Date(ms));
    }
}
