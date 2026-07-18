#!/usr/bin/env python3
"""
ALPHA-TRACKER — Patch du manifeste Android généré par Capacitor
@ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg

Exécuté par la GitHub Action après `npx cap add android`.
Injecte les permissions de tracking + le service natif + le BootReceiver
dans android/app/src/main/AndroidManifest.xml, sans écraser le reste.
"""

import re
import sys

MANIFEST = "android/app/src/main/AndroidManifest.xml"

PERMISSIONS = [
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
]

SERVICE_AND_RECEIVER = """
        <service
            android:name=".AlphaTrackerService"
            android:enabled="true"
            android:exported="false"
            android:stopWithTask="false"
            android:foregroundServiceType="location" />

        <receiver
            android:name=".BootReceiver"
            android:enabled="true"
            android:exported="true"
            android:directBootAware="true">
            <intent-filter android:priority="1000">
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
                <action android:name="android.intent.action.QUICKBOOT_POWERON" />
                <action android:name="com.htc.intent.action.QUICKBOOT_POWERON" />
            </intent-filter>
        </receiver>
"""


def main():
    try:
        with open(MANIFEST, "r", encoding="utf-8") as f:
            xml = f.read()
    except FileNotFoundError:
        print(f"[patch-manifest] introuvable : {MANIFEST}", file=sys.stderr)
        sys.exit(1)

    # 1. Permissions — insérées juste après la balise <manifest ...>,
    #    en évitant les doublons déjà présents (Capacitor ajoute INTERNET).
    perm_lines = ""
    for p in PERMISSIONS:
        if p not in xml:
            perm_lines += f'    <uses-permission android:name="{p}" />\n'

    if perm_lines:
        xml = re.sub(
            r"(<manifest\b[^>]*>)",
            r"\1\n" + perm_lines.rstrip("\n"),
            xml,
            count=1,
        )

    # 2. Service + receiver — insérés juste avant </application>
    if ".AlphaTrackerService" not in xml:
        xml = xml.replace("</application>", SERVICE_AND_RECEIVER + "    </application>", 1)

    with open(MANIFEST, "w", encoding="utf-8") as f:
        f.write(xml)

    print("[patch-manifest] OK — permissions + service + receiver injectés")


if __name__ == "__main__":
    main()
