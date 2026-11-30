# Console série Android

Terminal pour câbles console USB (RJ45-USB Fortinet, Cisco, HP/Aruba, Juniper…) sur Android, sans root.

## Câbles supportés
| Puce | Exemples |
|---|---|
| FTDI FT232R / FT230X… | Câble console Fortinet, la plupart des câbles RJ45-USB |
| Prolific PL2303 | Câbles génériques |
| Silicon Labs CP210x | Câbles Ubiquiti, cartes de dev |
| WCH CH340 / CH341 | Câbles bon marché |
| CDC-ACM | Port console USB intégré des Cisco (mini-B, micro-B), USB-C de certains FortiGate |

L'app s'ouvre automatiquement quand le câble est branché en USB OTG.

## Fonctions
- Terminal VT100 / xterm complet (émulateur Termux) : couleurs, menus, `vi`, défilement.
- Préréglages de ligne (bouton **Vitesse**) :
  - 9600 8N1 (Fortinet, Cisco…) ;
  - 115200 8N1 ;
  - de 2400 à 921600 bauds ;
  - 7E1.
- **Break** : signal BREAK de 500 ms, pour la récupération de mot de passe Cisco et ROMMON.
- **Log** : enregistre la session dans `Android/data/com.serialconsole/files/logs/`, avec un bouton pour partager le fichier.
- **Coller** : envoie le contenu du presse-papier ligne par ligne, avec une pause de 40 ms entre chaque ligne pour ne pas saturer les consoles lentes.
- **Écho** : écho local, pour les équipements qui ne renvoient pas ce qu'on tape.
- Barre de touches : Échap, Tab, Ctrl et Alt (verrouillables), flèches, ^C, ^Z, `? | / - ~`.
- Pincer pour zoomer, appui long pour sélectionner et copier.

## Build
```
./gradlew :app:assembleDebug
```
L'APK est généré dans `app/build/outputs/apk/debug/app-debug.apk`.

Pour les modules de bibliothèque, utiliser `:app:assembleDebug` plutôt que `assembleDebug`. Ce dernier construit aussi les AAR, qui demandent des dépendances Maven en plus.

## Bibliothèques intégrées
- `usbserial/` : [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android), licence MIT.
- `terminal-emulator/`, `terminal-view/` : [Termux](https://github.com/termux/termux-app), licence Apache 2.0.
  - `TerminalSession.java` a été réécrit : il n'y a plus de JNI ni de pty, et la session est reliée au port série.
  - `TerminalBitmap.java` : une constante d'API 35 a été remplacée par sa valeur.

Les licences sont dans `third_party/`.
