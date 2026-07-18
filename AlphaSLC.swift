import Foundation
import CoreLocation
import UIKit

/**
 ALPHA-TRACKER — Survie au force-quit iOS
 @ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg

 LE PROBLÈME
 -----------
 Sur iOS, quand l'utilisateur balaie l'app depuis le multitâche
 (force-quit), le système tue le process ET n'autorise AUCUN
 redémarrage automatique — pour un watcher de localisation standard.
 Le plugin Capacitor s'arrête donc net.

 LA SEULE SOLUTION AUTORISÉE PAR APPLE
 -------------------------------------
 startMonitoringSignificantLocationChanges() : c'est la seule API
 qui RELANCE l'app en tâche de fond après un force-quit, quand
 l'appareil change de cellule réseau (~500 m à quelques km).

 Précision moindre que le GPS continu, mais c'est le prix du
 force-quit. En pratique pour un enfant : on sait toujours dans
 quel quartier il se trouve, et dès qu'il rouvre l'app le GPS
 précis reprend la main.

 STRATÉGIE HYBRIDE (implémentée ici)
 -----------------------------------
 · App vivante (fg/bg)  → plugin Capacitor, GPS précis, 30 m
 · App force-quittée    → SLC natif, réveil ~500 m, POST direct
                          en Swift sans passer par la WebView
 */

@objc public class AlphaSLC: NSObject, CLLocationManagerDelegate {

    // MARK: - Configuration (miroir de src/tracker.ts)

    private static let endpoint =
        "https://uvjlrlbymzkogvsfrzdi.supabase.co/rest/v1/alpha_tracker_points"
    private static let apiKey =
        "sb_publishable_CIsER_ksjunmYC73dq3VPg_0lQjUvCL"

    @objc public static let shared = AlphaSLC()

    private let manager = CLLocationManager()
    private let deviceKey = "alpha_tracker_device_id"

    private override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.allowsBackgroundLocationUpdates = true
        manager.pausesLocationUpdatesAutomatically = false
    }

    // MARK: - Démarrage / arrêt

    /// À appeler au lancement de l'app ET après obtention de "Toujours".
    @objc public func start() {
        // Demande "Toujours" — iOS n'accorde d'abord que "Pendant l'utilisation",
        // puis propose lui-même l'upgrade après quelques usages en arrière-plan.
        manager.requestAlwaysAuthorization()

        guard CLLocationManager.significantLocationChangeMonitoringAvailable() else {
            NSLog("[AlphaTracker] SLC indisponible sur cet appareil")
            return
        }
        manager.startMonitoringSignificantLocationChanges()
        NSLog("[AlphaTracker] SLC démarré")
    }

    @objc public func stop() {
        manager.stopMonitoringSignificantLocationChanges()
        NSLog("[AlphaTracker] SLC arrêté")
    }

    // MARK: - Delegate CoreLocation

    public func locationManager(_ manager: CLLocationManager,
                                didUpdateLocations locations: [CLLocation]) {
        guard let loc = locations.last else { return }
        send(loc)
    }

    public func locationManager(_ manager: CLLocationManager,
                                didFailWithError error: Error) {
        NSLog("[AlphaTracker] Erreur localisation : \(error.localizedDescription)")
    }

    public func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus == .authorizedAlways {
            manager.startMonitoringSignificantLocationChanges()
        }
    }

    // MARK: - Transmission

    private func send(_ loc: CLLocation) {
        // Tâche de fond courte : iOS accorde ~30 s au réveil SLC,
        // largement suffisant pour un POST JSON.
        var bgTask: UIBackgroundTaskIdentifier = .invalid
        bgTask = UIApplication.shared.beginBackgroundTask(withName: "AlphaTrackerPost") {
            UIApplication.shared.endBackgroundTask(bgTask)
            bgTask = .invalid
        }

        let fmt = ISO8601DateFormatter()
        fmt.timeZone = TimeZone(identifier: "UTC")

        let payload: [String: Any] = [
            "device_id":   deviceId(),
            "lat":         loc.coordinate.latitude,
            "lng":         loc.coordinate.longitude,
            "accuracy":    loc.horizontalAccuracy,
            "speed":       max(loc.speed, 0),
            "altitude":    loc.altitude,
            "recorded_at": fmt.string(from: loc.timestamp)
        ]

        guard
            let url = URL(string: Self.endpoint),
            let body = try? JSONSerialization.data(withJSONObject: [payload])
        else {
            UIApplication.shared.endBackgroundTask(bgTask)
            return
        }

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(Self.apiKey, forHTTPHeaderField: "apikey")
        req.setValue("Bearer \(Self.apiKey)", forHTTPHeaderField: "Authorization")
        req.setValue("return=minimal", forHTTPHeaderField: "Prefer")
        req.httpBody = body
        req.timeoutInterval = 20

        URLSession.shared.dataTask(with: req) { _, response, error in
            if let error = error {
                NSLog("[AlphaTracker] Échec POST : \(error.localizedDescription)")
                // Sauvegarde locale pour renvoi au prochain réveil
                self.cache(payload)
            } else if let http = response as? HTTPURLResponse {
                NSLog("[AlphaTracker] POST → HTTP \(http.statusCode)")
                if !(200..<300).contains(http.statusCode) { self.cache(payload) }
                else { self.flushCache() }
            }
            UIApplication.shared.endBackgroundTask(bgTask)
        }.resume()
    }

    // MARK: - File hors-ligne

    private func cache(_ p: [String: Any]) {
        var stored = UserDefaults.standard.array(forKey: "alpha_tracker_cache") as? [[String: Any]] ?? []
        stored.append(p)
        if stored.count > 200 { stored.removeFirst(stored.count - 200) }
        UserDefaults.standard.set(stored, forKey: "alpha_tracker_cache")
    }

    private func flushCache() {
        guard
            let stored = UserDefaults.standard.array(forKey: "alpha_tracker_cache") as? [[String: Any]],
            !stored.isEmpty,
            let url = URL(string: Self.endpoint),
            let body = try? JSONSerialization.data(withJSONObject: stored)
        else { return }

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(Self.apiKey, forHTTPHeaderField: "apikey")
        req.setValue("Bearer \(Self.apiKey)", forHTTPHeaderField: "Authorization")
        req.setValue("return=minimal", forHTTPHeaderField: "Prefer")
        req.httpBody = body

        URLSession.shared.dataTask(with: req) { _, response, _ in
            if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) {
                UserDefaults.standard.removeObject(forKey: "alpha_tracker_cache")
            }
        }.resume()
    }

    // MARK: - Identifiant

    /// ID local anonyme. Pas d'IDFA, pas d'identifiant matériel.
    private func deviceId() -> String {
        if let id = UserDefaults.standard.string(forKey: deviceKey) { return id }
        let id = "dev_" + UUID().uuidString
        UserDefaults.standard.set(id, forKey: deviceKey)
        return id
    }
}


/*
 ═══════════════════════════════════════════════════════════════════
 INTÉGRATION — ios/App/App/AppDelegate.swift
 ═══════════════════════════════════════════════════════════════════

 1. Déposer ce fichier dans ios/App/App/AlphaSLC.swift
    (glisser-déposer dans Xcode, cocher "Copy items if needed")

 2. Dans AppDelegate.swift, méthode didFinishLaunchingWithOptions :

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions:
                     [UIApplication.LaunchOptionsKey: Any]?) -> Bool {

        // Si l'app est relancée par iOS suite à un événement de
        // localisation (donc après force-quit), on redémarre le SLC.
        if launchOptions?[.location] != nil {
            AlphaSLC.shared.start()
        }

        return true
    }

 3. Et au moment où l'utilisateur active le suivi dans l'UI, appeler
    aussi AlphaSLC.shared.start() — via un plugin Capacitor custom,
    ou simplement au lancement si le suivi est toujours actif.

 ═══════════════════════════════════════════════════════════════════
 Info.plist — clés requises
 ═══════════════════════════════════════════════════════════════════

 <key>UIBackgroundModes</key>
 <array><string>location</string></array>

 <key>NSLocationAlwaysAndWhenInUseUsageDescription</key>
 <string>Autorisez « Toujours » pour que vos parents sachent où vous
 êtes, même quand l'application est fermée.</string>

 <key>NSLocationWhenInUseUsageDescription</key>
 <string>Votre position s'affiche sur la carte familiale.</string>
*/
