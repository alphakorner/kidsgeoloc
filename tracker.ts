/**
 * ALPHA-TRACKER — Service de géolocalisation en arrière-plan
 * @ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg
 *
 * ARCHITECTURE :
 *   GPS natif (plugin background-geolocation, permission "Always Allow")
 *     → file d'attente locale persistée (zéro perte hors-ligne)
 *     → flush batché en POST HTTPS vers l'API REST Supabase (PostgREST, open-source)
 *
 * STRATÉGIE BATTERIE :
 *   1. distanceFilter : le GPS ne notifie qu'après X mètres parcourus
 *      (pas de polling temporel = le chip GPS dort quand tu ne bouges pas)
 *   2. Batching : on n'allume la radio réseau que tous les N points ou T secondes
 *      (le réveil radio 4G/5G coûte plus cher en batterie que le GPS lui-même)
 *   3. File persistée : coupure réseau = les points s'accumulent, rien n'est perdu,
 *      tout repart au prochain flush réussi.
 */

import { registerPlugin } from '@capacitor/core';
import type {
  BackgroundGeolocationPlugin,
  Location,
} from '@capacitor-community/background-geolocation';

const BackgroundGeolocation = registerPlugin<BackgroundGeolocationPlugin>(
  'BackgroundGeolocation'
);

/* ════════════════════════════════════════════════════════════════
   CONFIGURATION
   ════════════════════════════════════════════════════════════════ */

const CONFIG = {
  /** API REST publique du projet Supabase (PostgREST — moteur open-source) */
  ENDPOINT:
    'https://uvjlrlbymzkogvsfrzdi.supabase.co/rest/v1/alpha_tracker_points',

  /** Clé publishable (publique par design — la sécurité se fait côté RLS) */
  API_KEY: 'sb_publishable_CIsER_ksjunmYC73dq3VPg_0lQjUvCL',

  /** Distance (m) avant qu'un nouveau point soit émis par le GPS */
  DISTANCE_FILTER_M: 30,

  /** Flush réseau : dès que N points sont en attente… */
  BATCH_SIZE: 10,

  /** …ou toutes les T millisecondes s'il y a au moins 1 point */
  BATCH_INTERVAL_MS: 60_000,

  /** Clé de persistance de la file hors-ligne */
  QUEUE_STORAGE_KEY: 'alpha_tracker_queue_v1',

  /** Texte de la notification Android persistante (transparence utilisateur) */
  NOTIFICATION: {
    title: 'Alpha Tracker actif',
    message: 'Votre position est partagée avec votre espace Alpha Korner.',
  },
} as const;

/* ════════════════════════════════════════════════════════════════
   TYPES
   ════════════════════════════════════════════════════════════════ */

interface TrackPoint {
  device_id: string;
  lat: number;
  lng: number;
  accuracy: number | null;
  speed: number | null;
  altitude: number | null;
  recorded_at: string; // ISO 8601 UTC
}

/* ════════════════════════════════════════════════════════════════
   IDENTIFIANT D'APPAREIL (anonyme, généré localement)
   ════════════════════════════════════════════════════════════════ */

function getDeviceId(): string {
  const KEY = 'alpha_tracker_device_id';
  let id = localStorage.getItem(KEY);
  if (!id) {
    id = 'dev_' + crypto.randomUUID();
    localStorage.setItem(KEY, id);
  }
  return id;
}

/* ════════════════════════════════════════════════════════════════
   FILE D'ATTENTE PERSISTÉE (résilience hors-ligne)
   ════════════════════════════════════════════════════════════════ */

class PointQueue {
  private points: TrackPoint[] = [];

  constructor() {
    this.restore();
  }

  push(p: TrackPoint): void {
    this.points.push(p);
    this.persist();
  }

  get size(): number {
    return this.points.length;
  }

  /** Retire un lot de la file. En cas d'échec réseau, on le remet en tête. */
  takeBatch(): TrackPoint[] {
    const batch = this.points.splice(0, this.points.length);
    this.persist();
    return batch;
  }

  requeue(batch: TrackPoint[]): void {
    this.points = [...batch, ...this.points];
    this.persist();
  }

  private persist(): void {
    try {
      localStorage.setItem(CONFIG.QUEUE_STORAGE_KEY, JSON.stringify(this.points));
    } catch {
      /* stockage plein : on garde la file en mémoire uniquement */
    }
  }

  private restore(): void {
    try {
      const raw = localStorage.getItem(CONFIG.QUEUE_STORAGE_KEY);
      this.points = raw ? (JSON.parse(raw) as TrackPoint[]) : [];
    } catch {
      this.points = [];
    }
  }
}

/* ════════════════════════════════════════════════════════════════
   TRANSMISSION HTTPS → SUPABASE REST
   ════════════════════════════════════════════════════════════════ */

async function postBatch(batch: TrackPoint[]): Promise<boolean> {
  try {
    const res = await fetch(CONFIG.ENDPOINT, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        apikey: CONFIG.API_KEY,
        Authorization: `Bearer ${CONFIG.API_KEY}`,
        Prefer: 'return=minimal', // pas de body de réponse = moins d'octets
      },
      body: JSON.stringify(batch),
    });
    return res.ok;
  } catch {
    return false; // hors-ligne → le batch sera remis en file
  }
}

/* ════════════════════════════════════════════════════════════════
   SERVICE PRINCIPAL
   ════════════════════════════════════════════════════════════════ */

export class AlphaTracker {
  private watcherId: string | null = null;
  private flushTimer: ReturnType<typeof setInterval> | null = null;
  private queue = new PointQueue();
  private deviceId = getDeviceId();

  /** Callback optionnel pour mettre à jour l'UI (transparence utilisateur) */
  onPoint: ((p: TrackPoint) => void) | null = null;

  /**
   * Démarre le suivi.
   * Le prompt de permission natif s'affiche automatiquement ; si l'utilisateur
   * refuse "Always Allow", `openSettings()` permet de le guider vers les réglages.
   */
  async start(): Promise<void> {
    if (this.watcherId) return; // déjà actif

    this.watcherId = await BackgroundGeolocation.addWatcher(
      {
        backgroundTitle: CONFIG.NOTIFICATION.title,
        backgroundMessage: CONFIG.NOTIFICATION.message,
        requestPermissions: true,
        stale: false,
        distanceFilter: CONFIG.DISTANCE_FILTER_M,
      },
      (location?: Location, error?: { code?: string }) => {
        if (error) {
          if (error.code === 'NOT_AUTHORIZED') {
            // L'utilisateur a refusé : on l'invite à ouvrir les réglages
            if (
              window.confirm(
                'Alpha Tracker a besoin de votre position pour fonctionner.\n' +
                  'Ouvrir les réglages pour autoriser la localisation ?'
              )
            ) {
              BackgroundGeolocation.openSettings();
            }
          }
          return;
        }
        if (location) this.handleLocation(location);
      }
    );

    // Flush périodique de sécurité (points restants < BATCH_SIZE)
    this.flushTimer = setInterval(() => {
      void this.flush();
    }, CONFIG.BATCH_INTERVAL_MS);
  }

  /** Arrête proprement le suivi et vide la file. */
  async stop(): Promise<void> {
    if (this.watcherId) {
      await BackgroundGeolocation.removeWatcher({ id: this.watcherId });
      this.watcherId = null;
    }
    if (this.flushTimer) {
      clearInterval(this.flushTimer);
      this.flushTimer = null;
    }
    await this.flush(); // derniers points
  }

  get isRunning(): boolean {
    return this.watcherId !== null;
  }

  /* ── Interne ─────────────────────────────────────────────────── */

  private handleLocation(loc: Location): void {
    const point: TrackPoint = {
      device_id: this.deviceId,
      lat: loc.latitude,
      lng: loc.longitude,
      accuracy: loc.accuracy ?? null,
      speed: loc.speed ?? null,
      altitude: loc.altitude ?? null,
      recorded_at: new Date(loc.time ?? Date.now()).toISOString(),
    };

    this.queue.push(point);
    this.onPoint?.(point);

    if (this.queue.size >= CONFIG.BATCH_SIZE) {
      void this.flush();
    }
  }

  private flushing = false;

  private async flush(): Promise<void> {
    if (this.flushing || this.queue.size === 0) return;
    this.flushing = true;

    const batch = this.queue.takeBatch();
    const ok = await postBatch(batch);
    if (!ok) this.queue.requeue(batch); // rien n'est perdu

    this.flushing = false;
  }
}

/* ════════════════════════════════════════════════════════════════
   UTILISATION DANS TA PWA
   ════════════════════════════════════════════════════════════════

   import { AlphaTracker } from './tracker';

   const tracker = new AlphaTracker();

   // UX synergologie : le bouton explique le bénéfice AVANT le prompt natif
   document.querySelector('#btn-track')!.addEventListener('click', () => {
     if (tracker.isRunning) {
       tracker.stop();
     } else {
       tracker.start();
     }
   });

   tracker.onPoint = (p) => {
     console.log('Point enregistré', p.lat, p.lng);
   };
*/
