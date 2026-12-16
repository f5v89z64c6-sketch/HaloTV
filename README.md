<p align="center">
  <img src="app/src/main/res/drawable-xhdpi/tv_banner.png" alt="HaloTV" width="480">
</p>

# HaloTV

Éclairage d'ambiance pour Android TV : HaloTV analyse l'image affichée par le
téléviseur et pilote en temps réel une ampoule connectée **Shelly** placée derrière
l'écran, pour prolonger les couleurs de l'image sur le mur.

*Ambient bias lighting for Android TV: HaloTV captures the screen and drives a
Shelly RGB bulb over the local network in real time. The interface is in French.*

> HaloTV est un projet personnel indépendant. Il n'est ni affilié à Shelly
> (Allterco) ni approuvé par cette société, ni par aucun fabricant de téléviseurs.

## Fonctionnement

- Capture de l'écran via l'API `MediaProjection` en basse définition (160×90),
  analyse de la moitié haute de l'image (bandes noires ignorées).
- Teinte pondérée vers les couleurs vives et saturées, avec un dégradé vertical
  réglable qui privilégie le haut de l'image ; écran noir → ampoule éteinte.
- Correction couleur en lumière linéaire et calibration de l'ampoule.
- Envoi des commandes en UDP (RPC Shelly) sur le réseau local, cadence adaptée au
  temps de réponse de l'ampoule. Aucune donnée ne quitte le réseau local.
- Vidéos 4K : capture ralentie ou mise en pause automatiquement.
- Vidéos protégées (DRM, image noire à la capture) : blanc fixe de teinte réglable.
- Restauration de l'état d'origine de l'ampoule à l'arrêt ou à la mise en veille.
- Paramètres de rendu réglables en direct : luminosité maximale, intensité des
  couleurs, priorité aux couleurs vives, priorité au haut de l'écran, gamma…

## Matériel

- **Téléviseur** : Android TV 8.0 ou plus récent (minSdk 26). Testé sur un TCL
  U49P6046 (Android 8, 1080p).
- **Ampoule** : Shelly de génération 2 ou plus récente exposant un composant
  `RGBCCT` (API RPC). Testé avec une ampoule Shelly RGBCCT.

## Installation

### Avec l'APK déjà compilé (recommandé)

Télécharger `HaloTV-<version>.apk` depuis la page
[Releases](https://github.com/f5v89z64c6-sketch/HaloTV/releases/latest), puis
l'installer sur le téléviseur par l'un de ces moyens :

- **Avec `adb`** depuis un ordinateur (débogage réseau activé sur la TV) :
  ```bash
  adb connect <ip-du-televiseur>
  adb install HaloTV-<version>.apk
  ```
- **Sans ordinateur** : copier l'APK sur une clé USB et l'ouvrir avec un
  gestionnaire de fichiers sur la TV, ou le télécharger directement avec une app
  comme *Downloader*. Android demande alors d'autoriser l'installation
  d'applications de sources inconnues pour cette app.

### En compilant soi-même

```bash
./gradlew assembleDebug
adb connect <ip-du-televiseur>
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Une version compilée soi-même porte une autre signature que celle des Releases :
pour passer de l'une à l'autre, il faut d'abord désinstaller l'app.

Facultatif, pour la détection des vidéos 4K (permission de développement à
accorder une seule fois) :

```bash
adb shell pm grant com.halotv.app android.permission.DUMP
```

Une fois l'installation terminée, le débogage USB/réseau du téléviseur peut être
désactivé : l'app n'en a plus besoin.

## Utilisation

1. Ouvrir HaloTV depuis l'écran d'accueil du téléviseur.
2. L'app recherche l'ampoule Shelly sur le réseau local et la choisit d'office
   (bouton « Rechercher l'ampoule » pour relancer). Si elle n'est pas trouvée,
   saisir son adresse IP (visible dans l'app Shelly ou sur l'interface de la box).
3. Démarrer la capture et accepter l'autorisation de capture d'écran d'Android
   (cocher « Ne plus afficher » pour que les démarrages suivants soient silencieux).
4. Ajuster au besoin les **Paramètres de rendu**.

Ensuite, la capture démarre automatiquement à chaque ouverture de l'app.

## Outil de calibration macOS

Le dossier [`macOSCalibration`](macOSCalibration) contient une app macOS
indépendante qui mesure les couleurs réellement produites par l'ampoule avec une
caméra (ou un iPhone en recopie) et exporte les résultats en CSV. Voir son
[README](macOSCalibration/README.md).

## Limites connues

- Les contenus protégés par DRM (Netflix, etc.) apparaissent noirs à la capture :
  l'ampoule passe alors en blanc fixe.
- La capture `MediaProjection` dépend du téléviseur : certains modèles ne capturent
  pas la couche vidéo matérielle.
- Une seule ampoule est pilotée.

## Crédits

- Police [Montserrat](https://github.com/JulietaUla/Montserrat), sous licence SIL
  Open Font License 1.1 (voir [`licenses/Montserrat-OFL.txt`](licenses/Montserrat-OFL.txt)).

## Licence

Code distribué sous licence [MIT](LICENSE). La police Montserrat reste sous sa
propre licence (OFL 1.1).
