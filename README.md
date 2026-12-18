# Spool

Enregistreur audio de poche pour Android, pensé comme une petite machine à bande : une grande bobine qu'on fait tourner du doigt, trois pistes et un écran minimal.

## Fonctions

- **Bobine tactile** : elle tourne avec la lecture. Tournez-la du doigt pour scrubber l'audio comme sur une bande (½ tour = 1 s), avec retour haptique. Un swipe rapide la lance : elle continue sur son élan et ralentit seule ; en lecture, cet élan s'ajoute à la vitesse de lecture puis y revient en douceur. Posez le doigt pour freiner la bande.
- **3 pistes** : touches `1` `2` `3`. Appui long = effacer la piste (avec confirmation).
- **MIX** : lecture des 3 pistes ensemble ; pendant l'enregistrement, écoute des autres pistes (overdub).
- **Transport** : `●` enregistrer · `▶` lecture/pause · `■` stop (deux fois = retour au début).
- **Vitesse** : `−` / `+` de ×0,5 à ×2 par crans (la hauteur suit, comme une bande) ; glissez le doigt à gauche ou à droite sur `−` ou `+` pour un réglage continu (varispeed) · `REV` lecture inversée.
- **Punch-in / punch-out** : posez `A` et `B` autour d'un passage, puis appui long sur `●`. La bande repart 2 s avant `A`, le micro remplace la piste de `A` à `B` (raccords en fondu), le reste est intact.
- **Rebond** (appui long sur `MIX`, ou menu) : les 3 pistes sont mélangées sur une seule, avec volumes et balances, pour libérer les deux autres.
- **Métronome** (menu) : décompte de 4 temps avant `●`, clic pendant l'enregistrement, de 40 à 240 BPM. Les clics ne sont jamais enregistrés sur la piste ; mettez un casque pour que le micro ne les capte pas.
- **Effets de bande** (touche `FX`) : pleurage, scintillement, saturation, souffle, filtre lo-fi et moteur (temps de démarrage et de freinage de la bande). Ils s'entendent en lecture et sont inclus à l'export.
- **Bruits de mécanique** (molette `MÉCA` du panneau FX) : clac des touches, ronronnement du moteur en lecture, frottement de la bande quand on tourne la bobine. Ils ne s'entendent qu'en direct : jamais enregistrés ni exportés.
- **Profils d'effets** (panneau `FX`) : Neuf, Studio, Cassette, Baladeur, Dictaphone, Lo-fi, Grenier, Ralenti, plus vos propres profils (« + Enregistrer », appui long pour supprimer).
- **Table de mixage** (touche `FX`) : volume et balance pour chacune des 3 pistes.
- **Repères** `◆1` `◆2` `◆3` : appui long pour poser un repère, appui pour y sauter (3 par piste).
- **Boucle A-B** : `A` marque le début, `B` la fin et lance la boucle ; appui long sur `A` ou `B` pour l'effacer.
- **Écran** : mode, temps, piste, vitesse, forme d'onde ±2 s autour de la tête, vu-mètre. Touchez l'écran pour voir la **piste entière** ; touchez ou glissez alors sur la forme d'onde pour déplacer la tête.
- **IMPORT** (en haut) : charge un fichier audio (MP3, AAC/M4A, FLAC, OGG/Opus, WAV…) sur la piste choisie, jusqu'à 12 min, pour le lire, le scrubber ou l'accompagner. Vous pouvez aussi ouvrir ou partager un fichier audio vers Spool depuis une autre app : il vous demande alors sur quelle piste le poser.
- **Stéréo** : les morceaux importés gardent leur stéréo ; le micro enregistre en mono.
- **EXPORT** : la piste ou le mixage, en WAV stéréo 44,1 kHz / 16 bits ou en M4A (AAC 192 kb/s, environ 7 fois plus léger), dans `Musique/Spool/`, puis **Partager** pour l'envoyer directement (messagerie, Drive…).
- **Bandes** (menu) : plusieurs bandes de 3 pistes chacune, avec leurs repères et leur table de mixage ; créer, renommer, supprimer, passer de l'une à l'autre.
- **Boîtier** (menu) : Crème, Noir, Aluminium ou Rouge vintage.
- **Menu** : touchez « spool ▾ » en haut à gauche (bandes, rebond, métronome, boîtier, mises à jour).
- **Widget** d'écran d'accueil : `●` ouvre Spool et lance une prise, `▶` lit ou met en pause la bande sans ouvrir l'app.
- **Enregistrement en arrière-plan** : quittez l'app ou éteignez l'écran pendant une prise, le micro continue (notification avec chrono et « Arrêter et sauvegarder »).
- **Lecture en arrière-plan** : quittez l'app pendant la lecture, la bande continue. Une notification (et l'écran verrouillé) donne lecture/pause et arrêt ; la lecture se met en pause si les écouteurs sont débranchés ou si une autre app prend le son.
- Sauvegarde automatique des pistes entre deux sessions.
- **Mises à jour intégrées** : Spool regarde une fois par jour s'il existe une release plus récente sur GitHub (menu « spool ▾ » → Vérifier les mises à jour), télécharge l'APK et lance l'installation. Les pistes sont conservées. Le dépôt doit être public pour que l'app puisse lire les releases.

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
| `Mechanics.java` | Bruits de mécanique et clics du métronome, synthétisés en direct |
| `Exporter.java` | Encodage AAC / M4A (MediaCodec + MediaMuxer) |
| `ExportProvider.java` | Partage des exports sur Android 8 et 9 |
| `Store.java` | Bandes et réglages sauvegardés |
| `Theme.java` | Couleurs des boîtiers |
| `SpoolWidget.java` | Widget d'écran d'accueil |
| `KnobView.java` | Molettes du panneau FX |
| `ReelView.java` | La bobine dessinée et son geste de rotation |
| `DisplayView.java` | L'écran (temps, forme d'onde, vu-mètre) |
| `KeyView.java` | Touches dessinées avec relief et LED |
| `PlaybackService.java` | Lecture et enregistrement en arrière-plan : notification, contrôles média, focus audio |
| `MainActivity.java` | Mise en page et actions |

Aucune dépendance externe : uniquement le SDK Android.

## Licence

MIT — voir [LICENSE](LICENSE).
