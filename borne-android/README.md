# Borne

Écran de conduite pour tablette de voiture Android : carte et guidage GPS avec voix en français, musique, téléphone, applis. S'installe avec un seul fichier APK copié sur une clé USB. Application personnelle, sans lien avec Apple ni avec CarPlay : elle ne recopie pas l'écran d'un téléphone.

Android 5.0 ou plus récent. Sans services Google. Sans publicité ni compte ; rien n'est envoyé ailleurs qu'aux services de carte ci-dessous.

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
| `ui/` | la borne, les panneaux, les jauges |
| `sys/` | GPS, réglages, applis installées, réseau |

Toutes les tailles sont en `u`, 1/600 de la hauteur de l'écran (de la largeur en portrait) : les tablettes de voiture annoncent souvent une densité fausse, elle est ignorée.

## Services utilisés

Tous gratuits et sans clé, pour un usage personnel. Une diffusion large demanderait ses propres serveurs.

| Rôle | Service |
| --- | --- |
| Carte | [OpenFreeMap](https://openfreemap.org), schéma OpenMapTiles, données © contributeurs OpenStreetMap (ODbL) |
| Adresses françaises | Base Adresse Nationale (Géoplateforme) |
| Lieux, étranger | Nominatim |
| Itinéraires | serveur de démonstration OSRM, FOSSGIS (OSRM et Valhalla) en secours |

La carte déjà affichée reste sur la tablette (400 Mo au plus). La recherche et le calcul d'itinéraire demandent une connexion. Pas d'info trafic.

Police : B612, Airbus, licence SIL OFL 1.1 (`app/src/main/assets/fonts/OFL.txt`).
