# Sicherheit

DartCam ist für den privaten Gebrauch gedacht. Es gibt keine Konten, keine Registrierung, keinen eigenen Server, keine Werbung und keine Auswertung des Nutzerverhaltens.

## Was die App darf
| Berechtigung | Wofür |
|---|---|
| Kamera | Darts erkennen. Bilder bleiben im Arbeitsspeicher des Handys, sie werden weder gespeichert noch gesendet. |
| Internet | zweites Handy im eigenen Netz, Updates von GitHub |
| Installation anfragen | geprüftes Update an Android übergeben; du bestätigst jede Installation |

Auf Dateien greift sie nur zu, wenn du selbst einen Caller-Ordner auswählst, und nur auf diesen.

Profile und Statistik (Namen und Spielergebnisse) liegen im privaten Speicher der App und verlassen das Handy nicht. Ausnahme: Ist ein zweites Handy gekoppelt, bekommt es die Namen und den Stand des laufenden Spiels. Beim Deinstallieren werden die Daten gelöscht.

## Kein fremder Code
Die App lädt oder startet keinen Code: keine Webansicht, keine Skripte, keine Shell, kein Nachladen von Programmteilen. Ein Test bricht den Build ab, wenn so etwas hinzukommt oder die Berechtigungen wachsen. Tondateien des Callers werden nur vom Medienspieler des Systems abgespielt.

## Updates
1. Die App fragt höchstens einmal täglich (abschaltbar) bei GitHub nach, ob es eine neue Version gibt. GitHub sieht dabei wie bei jedem Webseitenaufruf die IP-Adresse.
2. Geladen wird nur auf Knopfdruck, nur über HTTPS und nur aus den Releases dieses Repos.
3. Geprüft werden Größe, SHA-256-Prüfsumme, App-Kennung, höhere Versionsnummer und derselbe Signaturschlüssel.
4. Android prüft die Signatur noch einmal und fragt vor der Installation.

Wer nur das GitHub-Konto übernimmt, aber den Signaturschlüssel nicht hat, kann kein Update einspielen. Der Schlüssel liegt als Secret bei GitHub Actions: Das GitHub-Konto deshalb mit Zwei-Faktor-Anmeldung schützen und niemandem Schreibrechte geben, dem du nicht vertraust.

## Zweites Handy
Der Anschluss ist nur offen, solange die Kopplung eingeschaltet ist, und nimmt nur Geräte aus dem eigenen Netz mit dem richtigen Code an. Übertragen werden Treffer, Spielstand, Spielernamen und Gerätebezeichnung, nie Kamerabilder. **Die Verbindung ist unverschlüsselt.** Jemand im selben WLAN könnte mitlesen oder den Spielstand verfälschen, mehr nicht. In fremden oder öffentlichen Netzen besser nicht verwenden.

## Lücke gefunden?
Bitte im Repo unter „Security → Report a vulnerability“ melden oder dem Herausgeber direkt Bescheid geben.
