package com.alphakorner.tracker;

/**
 * ALPHA-TRACKER — Relance automatique après reboot
 * @ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg
 *
 * Sans ce receiver, un simple redémarrage du téléphone de l'enfant
 * coupe le tracking jusqu'à ce que quelqu'un rouvre l'app manuellement.
 * Avec lui : le service repart tout seul, sans intervention.
 *
 * Écoute aussi MY_PACKAGE_REPLACED (mise à jour de l'app) et
 * QUICKBOOT_POWERON (ROMs HTC/Xiaomi qui n'émettent pas BOOT_COMPLETED).
 */

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "AlphaTracker";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        String action = intent.getAction();
        boolean shouldStart =
            Intent.ACTION_BOOT_COMPLETED.equals(action)
            || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
            || "android.intent.action.QUICKBOOT_POWERON".equals(action)
            || "com.htc.intent.action.QUICKBOOT_POWERON".equals(action);

        if (!shouldStart) return;

        Log.i(TAG, "Reboot détecté (" + action + ") → relance du service");

        Intent service = new Intent(context, AlphaTrackerService.class);

        // Android 8+ : un service lancé depuis le background DOIT être
        // démarré en foreground, sinon ANR immédiat.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(service);
        } else {
            context.startService(service);
        }
    }
}
