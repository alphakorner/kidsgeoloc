package com.alphakorner.tracker;

/**
 * ALPHA-TRACKER — Activité principale
 * @ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg
 *
 * Rôle : au premier lancement, demander les permissions nécessaires,
 * puis démarrer le service de localisation natif (qui, lui, survit à
 * la fermeture de l'app). L'écran web (www/index.html) ne fait
 * qu'afficher le statut ; toute la logique GPS est native.
 */

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.BridgeActivity;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends BridgeActivity {

    private static final int REQ_PERMS = 42;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ensurePermissionsThenStart();
    }

    /** Demande localisation + notifications (Android 13+) si manquantes. */
    private void ensurePermissionsThenStart() {
        List<String> needed = new ArrayList<>();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }

        // POST_NOTIFICATIONS requis pour la notification du foreground service (Android 13+)
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, "android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            needed.add("android.permission.POST_NOTIFICATIONS");
        }

        if (needed.isEmpty()) {
            startTracker();
        } else {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_PERMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        // On démarre dès que l'utilisateur a répondu. Le passage à "Toujours
        // autoriser" (arrière-plan) se fait ensuite via les Réglages — c'est
        // un comportement imposé par Android 10+, non contournable au 1er prompt.
        if (requestCode == REQ_PERMS) {
            startTracker();
        }
    }

    private void startTracker() {
        Intent svc = new Intent(this, AlphaTrackerService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }
}
