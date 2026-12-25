# Borne

Écran de conduite pour tablette de voiture Android : Waze ou sa propre carte pour le guidage, musique, téléphone, applis. S'installe avec un seul fichier APK copié sur une clé USB. Application personnelle, sans lien avec Apple, CarPlay ni Waze : elle ne recopie pas l'écran d'un téléphone.

Android 5.0 ou plus récent. Sans services Google. Sans publicité ni compte ; rien n'est envoyé ailleurs qu'aux services de carte ci-dessous.

## Installer

Copier l'APK sur la clé USB, l'ouvrir depuis le gestionnaire de fichiers de la tablette, accepter l'installation, puis suivre « Mise en route ».

Android 13 et les suivants grisent des interrupteurs aux applis venues d'un fichier ([paramètres restreints](https://support.google.com/android/answer/12623953?hl=fr)) : l'accès aux autres applis musicales, et depuis Android 15 celui de la petite borne. Une fois l'interrupteur grisé touché, « Autoriser les paramètres restreints » apparaît sous les trois points des infos de Borne. L'appli l'explique au moment voulu.

## Avec Waze

Dès que Waze est installée sur la tablette, elle guide à la place de Borne : le bouton Carte l'ouvre, la maison, le travail et les adresses cherchées lui sont envoyées par ses [liens officiels](https://developers.google.com/waze/deeplinks). Waze n'est pas fournie avec Borne et s'affiche dans sa propre fenêtre ; elle demande Android 10 et une connexion.

La petite borne reste posée par-dessus : sa calotte ramène à Borne, sa pierre commande la musique, et on la fait glisser où elle ne gêne pas. Il faut l'autorisation « Superposition aux autres applis », qu'Android refuse aux tablettes « Go » à petite mémoire ; le bouton Accueil d'Android reste alors le chemin du retour. Pendant ce temps, un service compte les kilomètres du trajet.

Un appui long sur Carte change d'appli de guidage ou revient à la carte de Borne. Sans Waze, Borne guide elle-même, voix comprise.

## Démo

`demo/` reproduit l'appli dans une page web, pour la montrer ou l'essayer sans tablette : mêmes écrans, vraie carte du centre de Paris, voiture qui roule toute seule. Waze et les autres applis ne s'y lancent pas ; la page dit à quel moment elles prennent l'écran. Trajet, adresses, morceaux et applis sont des exemples.

```sh
python3 -m http.server 8000 -d demo   # puis http://localhost:8000
```

HTML, CSS et JavaScript simples, sans dépendance ni étape de construction. Les données de `demo/carte/` viennent d'OpenFreeMap (© OpenMapTiles, © contributeurs OpenStreetMap, ODbL), réduites à ce que Borne dessine.

## Construire l'APK

Il faut le JDK 17 ou plus récent et le SDK Android 36 (`sdk.dir` dans `local.properties`).

```sh
./gradlew :app:assembleRelease
```

L'APK sort dans `app/build/outputs/apk/release/`. Sans `signing.properties`, il est signé avec la clé de test d'Android. Pour garder la même clé d'une version à l'autre, condition pour qu'Android accepte une mise à jour, créez `signing.properties` à côté de ce fichier (ignoré par git) :

```properties
storeFile=/chemin/vers/borne.keystore
storePassword=…
keyAlias=borne
keyPassword=…
```

## Vérifier

```sh
./gradlew :app:testDebugUnitTest                          # tests, sans réseau
./gradlew :app:testDebugUnitTest --tests '*Screens*' -Pscreens=/tmp/ecrans   # captures à toutes les tailles
./gradlew :app:testDebugUnitTest --tests '*Poke*' -Ppoke=20000                # 20 000 gestes au hasard par taille d'écran
```

## Où est quoi

| Dossier | Contenu |
| --- | --- |
| `map/` | tuiles vectorielles, dessin de la carte, noms, voie sur laquelle on roule |
| `nav/` | recherche d'adresse, itinéraire, suivi, phrases et voix |
| `music/` | lecteur intégré, clé USB, pilotage des autres lecteurs |
| `pages/` | les écrans |
| `ui/` | la borne, la petite borne, les panneaux, les jauges |
| `sys/` | GPS, choix du guidage, réglages, applis installées, réseau |

Toutes les tailles sont en `u`, 1/600 de la hauteur de l'écran (de la largeur en portrait) : les tablettes de voiture annoncent souvent une densité fausse, elle est ignorée.

## Services utilisés

Tous gratuits et sans clé, pour un usage personnel. Une diffusion large demanderait ses propres serveurs.

| Rôle | Service |
| --- | --- |
| Carte | [OpenFreeMap](https://openfreemap.org), schéma OpenMapTiles, données © contributeurs OpenStreetMap (ODbL) |
| Adresses françaises | Base Adresse Nationale (Géoplateforme) |
| Lieux, étranger | Nominatim |
| Itinéraires | serveur de démonstration OSRM, FOSSGIS (OSRM et Valhalla) en secours |

La carte déjà affichée reste sur la tablette (400 Mo au plus). La recherche et le calcul d'itinéraire demandent une connexion. Pas d'info trafic : c'est l'intérêt de Waze.

Police : B612, Airbus, licence SIL OFL 1.1 (`app/src/main/assets/fonts/OFL.txt`).
