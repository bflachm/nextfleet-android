# NextFleet für Android

*Unofficial Android client for the Nextcloud app NextFleet: log trips and fuel stops. English and German UI, beta.*

Beta. Ein unabhängiges Projekt, nicht die offizielle App von NextFleet oder Nextcloud.

Erfasst Fahrten und Tankstopps in der Nextcloud-App [NextFleet](https://apps.nextcloud.com/apps/nextfleet)
über deren öffentliche OCS-API v1 (`/ocs/v2.php/apps/nextfleet/api/v1`, ab NextFleet 1.0).

- **Anmeldung** über den Browser (Nextcloud Login Flow v2). Das App-Passwort liegt mit einem
  Schlüssel aus dem Android Keystore verschlüsselt auf dem Gerät und wird beim Abmelden widerrufen.
- **Fahrzeug** aus der Liste oder mit dem QR-Aufkleber von NextFleet wählen
  (`…/apps/nextfleet/?vehicle=<uuid>&entry=new`). Die App liest nur die Kennung und öffnet den Link nicht;
  Kamerabilder verlassen das Gerät nicht.
- **Bluetooth im Auto** (freiwillig): Verbindet oder trennt sich das verknüpfte Gerät, fragt eine
  Mitteilung nach Antritt oder Ende der Fahrt. Android weckt die App dafür; sie läuft nicht dauernd und
  sucht nicht selbst nach Geräten. Die Verknüpfung bleibt auf dem Gerät.
- **Fahrt**: Die API nimmt nur beendete Fahrten an. Der Antritt bleibt deshalb auf dem Gerät, bis
  die Fahrt beendet ist.
- **Start, Ziel und Tankstelle** (freiwillig): Die App liest den Standort nur, während sie offen ist,
  und schlägt ihn in OpenStreetMap nach. Dafür geht die Position an den öffentlichen Suchdienst
  [Photon](https://photon.komoot.io) von Komoot, der für massvolle Nutzung frei und ohne Garantie ist.
  Ist er nicht erreichbar, stehen bei Start und Ziel die Koordinaten da.
- **Ohne Netz** warten Einträge auf dem Gerät und werden später gesendet, dank `client_uuid` nie doppelt.

## Bauen

Benötigt JDK 21 und das Android SDK (Pfad in `local.properties` als `sdk.dir=…`).

    export JAVA_HOME=~/Library/Android/jdk-21/Contents/Home
    ./gradlew testDebugUnitTest assembleRelease

Die APK liegt danach unter `app/build/outputs/apk/release/`. Sie ist mit dem Debug-Schlüssel
`~/.android/debug.keystore` signiert. Updates lassen sich nur mit demselben Schlüssel installieren,
also sichern.

## Versionen

Bis zur ersten stabilen Version heissen die Versionen `1.0.0-beta.N`, danach `1.0.0`, `1.0.1`
(Korrekturen), `1.1.0` (Funktionen). Vor jeder Weitergabe in `app/build.gradle.kts` `versionCode` um
eins erhöhen und `versionName` anpassen, [CHANGELOG.md](CHANGELOG.md) ergänzen und den Stand mit
`git tag -a v<versionName>` markieren.

Zu jeder Version gehört je eine Datei `fastlane/metadata/android/<Sprache>/changelogs/<versionCode>.txt`
(höchstens 500 Zeichen). Daraus und aus den Texten und Bildern daneben entsteht die Seite im Store.

## Lizenz

Copyright (C) 2026 Beat. Freie Software unter der [GNU GPL, Version 3](LICENSE) oder später.

Die Symbole für Auto, Zapfsäule und Menü stammen aus den Material Icons von Google (Apache-Lizenz 2.0).
Adressen und Tankstellen: © OpenStreetMap-Mitwirkende (ODbL).
