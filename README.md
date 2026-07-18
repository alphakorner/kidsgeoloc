# ALPHA-TRACKER · Plug-and-play
`@ By Brice Jct · Alpha OS · Groupe Alpha Nex Strasbourg`

**Tu publies. GitHub construit l'APK tout seul. Le bouton du site s'y branche
automatiquement.** Tu ne compiles rien sur ta machine.

---

## Ce qui se passe quand tu pushes

```
   git push
      │
      ▼
GitHub Actions (.github/workflows/build-apk.yml)
   · installe Capacitor + Android SDK (fournis par GitHub)
   · injecte le service natif + patche le manifeste
   · compile l'APK
   · crée la Release "latest" avec alpha-tracker.apk attaché
      │
      ▼
Le bouton "Télécharger l'APK" du site pointe automatiquement
sur cette Release. Zéro configuration.
```

Premier build : ~5 min. Suis-le dans l'onglet **Actions** du dépôt.

---

## Publication en 3 étapes

### 1 · Créer le dépôt et tout uploader

1. GitHub → **New repository** → nom `alpha-tracker` → **Public** → *Create*
2. **Add file → Upload files** → glisse **tout le contenu de ce dossier**
   (garde bien le dossier `.github` et le dossier `www` — voir plus bas)
3. **Commit changes**

Dès le commit, l'onglet **Actions** lance le build de l'APK.

### 2 · Activer le site

**Settings → Pages** → Source : `Deploy from a branch` → `main` / `/ (root)` → **Save**

Ton poste de contrôle est en ligne :
```
https://<ton-compte>.github.io/alpha-tracker/
```

### 3 · C'est tout

Le site détecte seul l'URL de la Release. Quand le build est fini, le bouton
**Télécharger l'APK** fonctionne. Rien à configurer.

---

## Les 2 dossiers qui doivent rester des dossiers

Tu voulais tout à plat. Deux exceptions sont **imposées par les outils**, pas
par moi :

| Dossier | Pourquoi obligatoire |
|---|---|
| `.github/workflows/` | GitHub **exige** que les workflows soient exactement là. Ailleurs, ils sont ignorés. |
| `www/` | Capacitor a besoin d'un dossier web à encapsuler pour l'app enfant. C'est l'écran de statut affiché sur le téléphone. |

Tout le reste (le site parent) est **à plat, à la racine**, comme tu l'as
demandé.

---

## Les 2 boutons du menu de gauche

Un tiroir se déplie depuis la gauche (poignée « Installer »). Il contient :

- **Android — Télécharger l'APK** : télécharge le vrai fichier `.apk`,
  installable en une touche. Fonctionne dès que le premier build est passé.
- **iPhone / iPad — Ouvrir TestFlight** : voir ci-dessous.

Le site met en avant automatiquement la carte correspondant au téléphone qui
ouvre la page.

---

## iOS : pourquoi le bouton ne télécharge pas de fichier

Tu voulais un bouton iOS qui télécharge et installe, comme l'Android. **Apple
l'interdit, techniquement, sans aucune exception** : aucun site web ne peut
livrer une app iOS installable. Ce n'est pas une limite de ce projet, c'est
verrouillé dans iOS lui-même.

Les seuls chemins qui existent réellement :

| Chemin | Coût | Cliquable ? |
|---|---|---|
| **TestFlight** | 99 €/an | ✅ oui, install en 2 touches |
| App Store | 99 €/an | review de plusieurs semaines |
| Xcode gratuit | 0 € | ❌ expire en 7 jours, inutilisable |

Le bouton iOS est **déjà en place**. Le jour où tu prends le compte Apple, tu
colles ton lien TestFlight dans `TESTFLIGHT_URL` (haut de `index.html`) et il
s'active. En attendant, il explique la marche à suivre au lieu d'un lien mort.

**Recommandation : Android pour le téléphone enfant.** 0 €, installation
directe, et le suivi survit vraiment à la fermeture de l'app — ce qui n'est de
toute façon pas possible sur iOS (force-quit non contournable).

---

## Brancher Supabase (quand tu veux)

Ouvre `index.html` directement sur GitHub (crayon ✏️), modifie les 2 lignes en
haut du `<script>` :

```js
const SUPABASE_URL = 'https://xxxxx.supabase.co';
const SUPABASE_KEY = 'sb_publishable_xxxxx';
```

Puis dans Supabase : **SQL Editor** → colle `schema.sql` → **Run**.

Tant que ce n'est pas fait, le site ne plante pas : il affiche « À configurer ».

---

## Signer l'APK pour la vraie distribution (optionnel)

Le build par défaut est **signé en debug** : installable, parfait pour tester.
Pour une distribution durable (mises à jour, Play Store), passe en signature
release :

1. Génère une clé : `keytool -genkey -v -keystore alpha.keystore -alias a -keyalg RSA -keysize 2048 -validity 10000`
2. Encode-la : `base64 alpha.keystore > alpha.b64`
3. GitHub → **Settings → Secrets and variables → Actions** → ajoute
   `KEYSTORE_B64`, `KEYSTORE_PASS`, `KEY_ALIAS`
4. Dis-le moi : je te fournis la variante `assembleRelease` du workflow.

Pour un usage familial, **le debug suffit largement** — n'y touche pas tout de
suite.

---

## Inventaire du dépôt

| Fichier / dossier | Rôle | Servi par Pages |
|---|---|---|
| `index.html` | Poste de contrôle + tiroir d'installation | ✅ |
| `manifest.webmanifest`, `sw.js` | PWA installable + hors-ligne | ✅ |
| `icon-*.png` | Icônes radar | ✅ |
| `.nojekyll` | Force GitHub à tout servir tel quel | ✅ |
| `.github/workflows/build-apk.yml` | **Build APK automatique** | — |
| `www/index.html` | Écran de l'app enfant | — (build) |
| `package.json`, `capacitor.config.json` | Config du wrapper | — (build) |
| `MainActivity.java` | Démarre le service au lancement | — (build) |
| `AlphaTrackerService.java` | Service qui survit au kill | — (build) |
| `BootReceiver.java` | Relance après reboot | — (build) |
| `patch-manifest.py` | Injecte permissions + service en CI | — (build) |
| `AndroidManifest-additions.xml` | Référence des permissions | — |
| `AlphaSLC.swift` | Localisation iOS (si compte Apple) | — |
| `tracker.ts` | Variante plugin Capacitor (référence) | — |
| `schema.sql` | À coller dans Supabase | — |

---

## ⚖ Rappel légal

Géolocaliser **son propre enfant mineur** est légal (autorité parentale,
art. 371-1 du Code civil). La CNIL recommande d'en informer l'enfant — c'est
pourquoi la notification Android reste visible en permanence. Le même
dispositif sur un tiers sans son accord relève de l'art. 226-1 du Code pénal.
