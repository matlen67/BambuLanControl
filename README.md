# BambuLanControl

Native Android-App für die lokale Überwachung eines Bambu Lab P1P im LAN-Only-Modus, ohne Bambu-Konto, Cloud oder ioBroker. Version **0.1.0** ist eine erste Entwicklungsfassung, noch nicht an einem echten P1P validiert.

Das Dark-Mode-Dashboard orientiert sich an [SmartPlugControl2](https://github.com/matlen67/SmartPlugControl2): Material 3, mintfarbene Akzente, dunkelblaue Karten und vertraute Einstellungen.

## Funktionen

- Direkte MQTT-Verbindung über TLS zum Drucker, mit automatischer Wiederverbindung.
- Druckzustand, Dateiname, Fortschritt, geschätzte Restzeit, Schichten, Düsen- und Betttemperaturen (Ist/Soll), Lüfter, Geschwindigkeitsmodus und Fehlercode, soweit die Firmware diese Werte meldet.
- JPEG-Liveansicht der optionalen P1P-Kamera mit Vollbild und Ein-/Ausschalter, unabhängig von MQTT. Niedrige Bildrate durch Druckerhardware.
- Verschlüsselte Speicherung der IP-Adresse, Seriennummer und des LAN Access Codes mit Android Keystore (AES-GCM), kein Backup.
- Verbindungen sind auf den sichtbaren App-Betrieb ausgerichtet; beim Verlassen werden sie beendet (Socket-Zeitlimits können die Beendigung verzögern).

## Installation und lokaler Test

1. Repository klonen und Entwicklungsbranch auswählen: `git clone -b develop/0.1.0 https://github.com/matlen67/BambuLanControl.git`
2. In Android Studio den Projektordner öffnen. JDK 17, Android SDK 35 und Gradle Wrapper 8.9 verwenden. Android 8 (API 26) oder neuer wird unterstützt.
3. Gradle synchronisieren. Das Projekt kann anschließend lokal auf einem Android-Gerät gestartet werden. Keine GitHub Actions sind eingerichtet.
4. Am Drucker unter WLAN LAN-Only aktivieren und bei neueren Firmwareständen ggf. Developer Mode aktivieren. IP, Seriennummer und LAN Access Code bereithalten.
5. Handy mit dem gleichen erreichbaren WLAN verbinden. In der App die drei Werte eingeben und speichern.

Nur private IPv4-Adressen (RFC1918 sowie Link-Local) werden unterstützt. Für einen VPN-Zugriff sollte der Drucker ebenfalls über eine private IPv4-Adresse erreichbar sein. Keine Ports ins Internet weiterleiten.

## Protokoll und Architektur

| Verbindung | Details |
|---|---|
| MQTT | MQTT 3.1.1 über TLS, TCP 8883, Benutzer `bblp`, Passwort LAN Access Code |
| Meldungen | `device/<serial>/report`; P1 meldet Änderungen, fehlende Felder werden nicht überschrieben |
| Vollstatus | `device/<serial>/request` mit `pushing.pushall`; keine laufenden Kurzintervallabfragen, beim Verbindungsaufbau bzw. bei ausbleibendem Status frühestens nach fünf Minuten erneut innerhalb einer laufenden Verbindung; Wiederverbindungsanfragen werden begrenzt |
| Kamera | TCP 6000 über TLS; Authentifizierung (80 Byte), anschließend 16-Byte-Header mit little-endian JPEG-Länge und JPEG-Nutzdaten |
| TLS | Eingebettete Bambu-CA-Zertifikate aus OpenBambuAPI und Prüfung des Zertifikat-CN gegen die eingegebene Seriennummer; kein Trust-All-Fallback |
| App | Kotlin 2.1.21, Jetpack Compose, Android Gradle Plugin 8.7.3, Paho MQTT |

MQTT und Kamera laufen unabhängig in IO-Coroutines. Die Kamera verwirft ungültige Frames und beschränkt Framegröße und Auflösung. Der Status zeigt fehlende Daten als Strich statt als Null. Ein Zeitstempel macht alte Meldungen sichtbar. Steuerungsbefehle (außer der lesenden Vollstatus-Anfrage) sind bewusst nicht enthalten.

Protokollreferenzen (Community-Reverse-Engineering, keine garantierte Hersteller-API):

- [OpenBambuAPI MQTT](https://github.com/Doridian/OpenBambuAPI/blob/main/mqtt.md)
- [OpenBambuAPI Video](https://github.com/Doridian/OpenBambuAPI/blob/main/video.md)
- [OpenBambuAPI TLS](https://github.com/Doridian/OpenBambuAPI/blob/main/tls.md)
- [BBL CA-Zertifikatsbundle](https://github.com/Doridian/OpenBambuAPI/blob/main/examples/ca_cert.pem) (unveränderte öffentliche Zertifikate)
- [Bambu Lab LAN Mode](https://wiki.bambulab.com/en/knowledge-sharing/enable-lan-mode)

## Fehlerbehebung

- **MQTT nicht verbunden:** IP, LAN Access Code, Seriennummer (exakt wie am Gerät), Netzwerk und Developer Mode prüfen. Gast-WLAN/Client-Isolation darf den Zugriff nicht blockieren.
- **TLS-Fehler:** Uhrzeit, Seriennummer und Firmware prüfen. Das Zertifikat wird nicht ungeprüft akzeptiert.
- **MQTT verbunden, aber keine Daten:** Seriennummer und Firmware prüfen; P1 kann Meldungen nur bei Änderungen senden. 
- **Kamera ohne Bild:** Beim P1P muss eine Kamera installiert sein; ggf. OrcaSlicer-/Studio-Livebild schließen. Die MQTT-Statusanzeige bleibt separat aktiv.
- **Fehlende einzelne Werte:** Nicht alle Firmwarestände liefern alle Felder; die App zeigt unbekannte Werte als Strich.

## Testplan (noch nicht ausgeführt)

- Android-Studio-Sync und lokaler Build.
- Unit-Tests: `gradlew.bat testDebugUnitTest` bzw. `./gradlew testDebugUnitTest` (Parser, Kamera-Framegrenzen, Konfiguration).
- Auf Xiaomi mit echtem P1P: Zugangsdaten speichern, Status im Leerlauf sowie während Druck prüfen, Vollbild öffnen, WLAN unterbrechen und wieder verbinden, App schließen/öffnen, falschen Code und fehlende Kamera testen.
- Temperaturen, Restzeit und Fortschritt mit OrcaSlicer vergleichen.

## Roadmap

- AMS 2 Pro: Filamentslots und Material, Farben, AMS-Temperatur/-Feuchte und Trocknungsstatus nach Prüfung echter lokaler MQTT-Daten. Keine Annahme eines festen Schemas in 0.1.0.
- Optionale Drucksteuerung (Pause, Fortsetzen, Licht), sofern von Firmware und Developer Mode unterstützt.
- Weitere Druckermodelle, Benachrichtigungen und ggf. mehrere Geräte.

Unabhängiges Community-Projekt, nicht mit Bambu Lab verbunden. Lizenz: MIT.

Der Gradle Wrapper stammt aus dem offiziellen [Gradle-8.9.0-Tag](https://github.com/gradle/gradle/tree/v8.9.0) (Apache-2.0).
