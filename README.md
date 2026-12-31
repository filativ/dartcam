# DartCam

Android-App, die mit der Handykamera Darts auf einem Steeldart-Board erkennt, zusammenzählt und anzeigt.

- **Spiele:** 301/501/701 (Double In/Out, Checkout-Vorschlag), Cricket (Standard, Cut-Throat, ohne Punkte), Around the Clock, Highscore – allein oder zu zweit bis viert
- **Profile:** bis zu zehn Spieler mit Statistik, bis zu vier pro Spiel; alles bleibt auf dem Handy
- **Zweites Handy:** zweiter Blickwinkel gegen verdeckte Darts; jedes Handy kann einen Spieler anzeigen
- **Caller:** Beispielstimmen Englisch und Deutsch, eigener Ordner mit Tondateien

## Installieren

`DartCam.apk` aus dem neuesten [Release](../../releases/latest) auf dem Handy laden, antippen und „Installation aus dieser Quelle“ erlauben. Benötigt Android 8 oder neuer. Für zwei Handys die APK auf beiden installieren. Spätere Versionen bietet die App unter **Version und Update** selbst an.

## Aufstellen

1. Handy hochkant oder quer auf ein Stativ, seitlich vor das Board: etwa 80 cm Abstand, rund 40° von der Seite, außerhalb der Wurfbahn. Die Rückkamera zeigt zum Board, das Display zum Spieler. Genau von vorne funktioniert es schlecht, weil der Dart dann seine eigene Spitze verdeckt.
2. Das Board soll das Bild möglichst füllen, die 20 ist oben. Der ganze Doppelring muss sichtbar sein.
3. Gleichmäßiges Licht, am besten ein Lichtring. Einzelne Lampen von der Seite werfen lange Schatten.
4. In der App: **Board ausrichten → Board automatisch finden**. Liegt das Gitter genau auf den Drähten: **Speichern**. Sonst die vier Punkte auf die Drahtkreuzungen ziehen und **Verfeinern** tippen.

Wird das Stativ verschoben, muss neu ausgerichtet werden.

## Spielen

Mit leerem Board starten und warten, bis der Rand grün ist und oben „Wirf!“ steht. Nach jedem Dart erscheint das Feld. Der farbige Rand zeigt, was zu tun ist: grün „Wirf!“, gelb „Darts ziehen“, „Treffer prüfen“ „Kurz warten“ oder „Kamera prüfen“, rot „Überworfen“. Beim Ziehen der Darts wechselt die App zum nächsten Spieler.

- **Gelb umrandeter Dart:** knapp am Draht oder unsicher erkannt, bitte prüfen.
- **Falsch erkannt:** Dart antippen und das richtige Feld wählen. Ein leeres Feld antippen trägt einen Dart von Hand ein.
- **Board neu einmessen** (im Menü): nach Lichtwechsel oder wenn die Anzeige nicht mehr grün wird. Vorher alle Darts ziehen.

### Es wird nichts gezählt?

- **„misst Board ein“ bleibt stehen:** Das Bild ist zu unruhig. Stativ fest aufstellen, nichts vor dem Board bewegen. Nach 10 Sekunden erscheint ein Hinweis.
- **„nicht ausgerichtet“:** Board unter „Board ausrichten“ speichern. Quer- und Hochformat und jeder Zoom brauchen eine eigene Ausrichtung.
- **„Sicht verdeckt“:** Etwas steht vor dem Board oder das Licht hat sich stark geändert. Menü → „Board neu einmessen“.
- Im Menü zeigt die Zeile **Diagnose** die Messwerte der Erkennung.

## Zweites Handy

Beide Handys ins selbe WLAN (oder Hotspot eines der Handys). Auf dem Haupthandy **Zweites Handy → Dies ist das Haupthandy**, auf dem anderen **Dies ist die 2. Kamera** und den sechsstelligen Code eingeben. Danach auch dort das Board ausrichten. Am besten steht je ein Stativ links und rechts. Die Verbindung ist unverschlüsselt und nur für das eigene Heimnetz gedacht.

## Mehrere Linsen an einem Handy

Die Linsen eines Handys liegen nur 1–2 cm auseinander und sehen den Dart aus fast demselben Winkel. Gleichzeitig genutzt bringen sie keine zusätzliche Information. Unter „Board ausrichten“ kann man deshalb Linse und Zoom wählen: Die Hauptkamera ist der beste Start, Ultraweit verzerrt am Rand.

## Eigener Caller

Die Lautstärke der Stimme lässt sich unter **Caller** und im Spiel im **Menü** von 0 bis 200 % einstellen.

In der App unter **Caller → Ordner wählen** einen Ordner auf dem Handy festlegen und Tondateien (mp3, ogg, wav, m4a) hineinlegen. Der Dateiname bestimmt die Ansage:

| Datei | Ansage |
|---|---|
| `0` … `180` | Punkte der Aufnahme |
| `s1`…`s20`, `d1`…`d20`, `t1`…`t20`, `s25`, `bull`, `miss` | einzelner Dart |
| `gameon`, `gameshot`, `match`, `bust` | Spielstart, Leg, Match, überworfen |
| `require` | „You require“, danach folgt die Zahl |
| `closed` | Cricket-Zahl geschlossen |

Fehlende Dateien spricht der Beispiel-Caller. Die Vorlagen liegen hier unter `caller/` und lassen sich in der App in den eigenen Ordner kopieren.

Die Beispielstimmen sind künstlich erzeugt (Piper-Stimmen „joe“ und „thorsten“, Trainingsdaten CC0).

## Entwicklung

- `core/` – Bilderkennung, Spiellogik, Kopplung; reines Kotlin ohne Android
- `app/` – Oberfläche, Kamera, Ton
- Tests: `./gradlew :core:test :app:testDebugUnitTest`, APK: `./gradlew :app:assembleRelease`

## Neue Version veröffentlichen

1. In `app/build.gradle.kts` `versionCode` um 1 erhöhen und `versionName` setzen, in `CHANGELOG.md` einen Abschnitt ergänzen.
2. Änderung nach `main` bringen, dann unter **Actions → App veröffentlichen → Run workflow** starten.
3. GitHub testet, baut, signiert und veröffentlicht `DartCam.apk`. Die App bietet das Update dann an.

Nötig sind die Secrets `DARTCAM_KEYSTORE_B64` und `DARTCAM_KEYSTORE_PASSWORD`. Der Signaturschlüssel gehört **niemals** ins Repo. Geht er verloren, lassen sich installierte Apps nicht mehr aktualisieren. Lokal genügt eine Datei `keystore.properties` mit `storeFile` und `storePassword`.

Wie die App sich absichert, steht in [SECURITY.md](SECURITY.md).
