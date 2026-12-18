# Spool

Enregistreur audio de poche pour Android, pensé comme une petite machine à bande : une grande bobine qu'on fait tourner du doigt, trois pistes et un écran minimal.

## Fonctions

- **Bobine tactile** : elle tourne avec la lecture. Tournez-la du doigt pour scrubber l'audio comme sur une bande (½ tour = 1 s), avec retour haptique. Un swipe rapide la lance : elle continue sur son élan et ralentit seule ; en lecture, cet élan s'ajoute à la vitesse de lecture puis y revient en douceur. Posez le doigt pour freiner la bande.
- **3 pistes** : touches `1` `2` `3`. Appui long = effacer la piste (avec confirmation).
- **MIX** : lecture des 3 pistes ensemble ; pendant l'enregistrement, écoute des autres pistes (overdub).
- **Transport** : `●` enregistrer · `▶` lecture/pause · `■` stop (deux fois = retour au début).
- **Vitesse** : `−` / `+` de ×0,5 à ×2 (la hauteur suit, comme une bande) · `REV` lecture inversée.
- **Effets de bande** (touche `FX`) : pleurage, scintillement, saturation, souffle, filtre lo-fi et moteur (temps de démarrage et de freinage de la bande). Ils s'entendent en lecture et sont inclus à l'export.
- **Profils d'effets** (panneau `FX`) : Neuf, Studio, Cassette, Baladeur, Dictaphone, Lo-fi, Grenier, Ralenti, plus vos propres profils (« + Enregistrer », appui long pour supprimer).
- **Table de mixage** (touche `FX`) : volume et balance pour chacune des 3 pistes.
- **Repères** `◆1` `◆2` `◆3` : appui long pour poser un repère, appui pour y sauter (3 par piste).
- **Boucle A-B** : `A` marque le début, `B` la fin et lance la boucle ; appui long sur `A` ou `B` pour l'effacer.
- **Écran** : mode, temps, piste, vitesse, forme d'onde ±2 s autour de la tête, vu-mètre.
- **IMPORT** (en haut) : charge un fichier audio (MP3, AAC/M4A, FLAC, OGG/Opus, WAV…) sur la piste choisie, jusqu'à 12 min, pour le lire, le scrubber ou l'accompagner. Vous pouvez aussi ouvrir ou partager un fichier audio vers Spool depuis une autre app : il vous demande alors sur quelle piste le poser.
- **Stéréo** : les morceaux importés gardent leur stéréo ; le micro enregistre en mono.
- **EXPORT** : WAV stéréo 44,1 kHz / 16 bits de la piste ou du mixage dans `Musique/Spool/`.
- **Lecture en arrière-plan** : quittez l'app pendant la lecture, la bande continue. Une notification (et l'écran verrouillé) donne lecture/pause et arrêt ; la lecture se met en pause si les écouteurs sont débranchés ou si une autre app prend le son.
- Sauvegarde automatique des pistes entre deux sessions.
- **Mises à jour intégrées** : Spool regarde une fois par jour s'il existe une release plus récente sur GitHub (touchez l'en-tête « spool » pour vérifier tout de suite), télécharge l'APK et lance l'installation. Les pistes sont conservées. Le dépôt doit être public pour que l'app puisse lire les releases.

## Compiler

Prérequis : JDK 17 et le SDK Android (plateforme 34). Indiquez le chemin du SDK dans `local.properties` (`sdk.dir=...`) ou via `ANDROID_HOME`.

```sh
./gradlew assembleRelease
```

L'APK est produit dans `app/build/outputs/apk/release/`. Il est signé avec la clé de debug, ce qui suffit pour l'installer directement ; pour une publication sur un store, configurez votre propre clé de signature.

## Structure

| Fichier | Rôle |
|---|---|
| `AudioEngine.java` | Moteur audio : pistes PCM stéréo, lecture à vitesse variable, scrub, enregistrement, WAV |
| `AudioImporter.java` | Décodage des fichiers audio (MediaCodec) et rééchantillonnage à 44,1 kHz |
| `FxChain.java` | Effets de bande (pleurage, scintillement, saturation, souffle, lo-fi) |
| `KnobView.java` | Molettes du panneau FX |
| `ReelView.java` | La bobine dessinée et son geste de rotation |
| `DisplayView.java` | L'écran (temps, forme d'onde, vu-mètre) |
| `KeyView.java` | Touches dessinées avec relief et LED |
| `PlaybackService.java` | Lecture en arrière-plan : notification, contrôles média, focus audio |
| `MainActivity.java` | Mise en page et actions |

Aucune dépendance externe : uniquement le SDK Android.

## Licence

MIT — voir [LICENSE](LICENSE).
