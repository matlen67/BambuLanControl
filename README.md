# BambuLanControl

Native Android-App für die lokale Überwachung eines Bambu Lab P1P im LAN-Only-Modus, ohne Bambu-Konto oder Cloud. **Version 1.0.3** verbessert die MQTT-Wiederverbindung beim Öffnen der App und ergänzt einen manuellen Verbindungsversuch bei Fehlern. Seit Version 1.0.2 werden Benachrichtigungen ausschließlich in den App-Einstellungen verwaltet. Die Benachrichtigungstest-Schaltflächen bleiben wie seit Version 1.0.1 nur in Debug-Builds sichtbar. MQTT, Livebild, AMS-2-Pro-Rollenanzeige, lokale Druckersteuerung und die Benachrichtigung zum echten Druckende wurden am Bambu Lab P1P mit einem Xiaomi-Smartphone praktisch bestätigt.


## Funktionen

- Optionaler Android-Vordergrunddienst: Benachrichtigung zum Druckende und zu neuen Druckfehlern/ernsten HMS-Meldungen. Die lokale MQTT-Verbindung bleibt auch im Hintergrund erhalten.
- Druckersteuerung: Licht ein/aus, Pause, Fortsetzen und Druckabbruch mit Bestätigungsdialog. Keine weiteren Steuerbefehle.
- Direkte MQTT-Verbindung über TLS zum Drucker, mit automatischer Wiederverbindung. Bei einer unterbrochenen Verbindung kann das erneute Öffnen der App oder **Jetzt verbinden** die Wartezeit bis zum nächsten Versuch verkürzen. Kamera und MQTT bleiben unabhängig.
- Druckzustand, Dateiname, Fortschritt, geschätzte Restzeit, Schichten, Düsen- und Betttemperaturen (Ist/Soll), Lüfter, Geschwindigkeitsmodus und Fehlercode, soweit die Firmware diese Werte meldet.
- AMS-Übersicht: vier Slots pro Einheit, Filamentfarbe, Material und Bezeichnung, aktive Spule, Luftfeuchtigkeit, Temperatur sowie gemeldete Trocknungsphase und Restzeit des AMS 2 Pro, sofern lokal verfügbar.
- JPEG-Liveansicht der optionalen P1P-Kamera mit Vollbild und Ein-/Ausschalter, unabhängig von MQTT. Niedrige Bildrate durch Druckerhardware.
- Verschlüsselte Speicherung der IP-Adresse, Seriennummer und des LAN Access Codes mit Android Keystore (AES-GCM), kein Backup.
- Kamera nur bei sichtbarer App. MQTT bleibt mit aktivierter Hintergrundüberwachung verbunden; sonst wird es beim Verlassen beendet (Socket-Zeitlimits können die Beendigung verzögern).


<img width="415" height="903" alt="image" src="https://github.com/user-attachments/assets/edbf0af4-3c41-45c4-9104-9fe2316a86f9" />   <img width="415" height="903" alt="image" src="https://github.com/user-attachments/assets/25e36549-312d-41b3-ad75-89a40c758215" />



## Protokoll und Architektur

| Verbindung | Details |
|---|---|
| MQTT | MQTT 3.1.1 über TLS, TCP 8883, Benutzer `bblp`, Passwort LAN Access Code |
| Meldungen | `device/<serial>/report`; P1 meldet Änderungen, fehlende Felder werden nicht überschrieben |
| Vollstatus | `device/<serial>/request` mit `pushing.pushall`; keine laufenden Kurzintervallabfragen, beim Verbindungsaufbau bzw. bei ausbleibendem Status frühestens nach fünf Minuten erneut innerhalb einer laufenden Verbindung; Wiederverbindungsanfragen werden begrenzt |
| Kamera | TCP 6000 über TLS; Authentifizierung (80 Byte), anschließend 16-Byte-Header mit little-endian JPEG-Länge und JPEG-Nutzdaten |
| TLS | Eingebettete Bambu-CA-Zertifikate aus OpenBambuAPI und Prüfung des Zertifikat-CN gegen die eingegebene Seriennummer; kein Trust-All-Fallback |
| App | Kotlin 2.2.10, Jetpack Compose, Android Gradle Plugin 9.5.3, Paho MQTT |

MQTT und Kamera laufen unabhängig in IO-Coroutines. Die Kamera verwirft ungültige Frames und beschränkt Framegröße und Auflösung. Der Status zeigt fehlende Daten als Strich statt als Null. Ein Zeitstempel macht alte Meldungen sichtbar. Steuerbefehle verwenden dieselbe TLS-MQTT-Verbindung; sie werden nur nach explizitem Antippen und ohne Retain oder automatische Wiederholung gesendet.

Protokollreferenzen (Community-Reverse-Engineering, keine garantierte Hersteller-API):

- [OpenBambuAPI MQTT](https://github.com/Doridian/OpenBambuAPI/blob/main/mqtt.md)
- [OpenBambuAPI Video](https://github.com/Doridian/OpenBambuAPI/blob/main/video.md)
- [OpenBambuAPI TLS](https://github.com/Doridian/OpenBambuAPI/blob/main/tls.md)
- [BBL CA-Zertifikatsbundle](https://github.com/Doridian/OpenBambuAPI/blob/main/examples/ca_cert.pem) (unveränderte öffentliche Zertifikate)
- [Bambu Lab LAN Mode](https://wiki.bambulab.com/en/knowledge-sharing/enable-lan-mode)

## AMS-Protokoll (lesend)

- `print.ams.ams[]` und `tray[]` anhand ihrer IDs zusammenführen, statt fehlende Elemente bei P1-Delta-Meldungen zu verwerfen.
- `ams_exist_bits` und `tray_exist_bits` sind hexadezimale Anwesenheitsmasken; entnommene Spulen werden nicht als aktiv dargestellt.
- `tray_color` ist RGB(A), nicht ARGB. Die letzte Byteposition ist Alpha. Leere/ungültige Farben bleiben unbekannt.
- `tray_now` bezeichnet auf P1 den globalen Slot (Einheit × 4 + Slot); 254 = externe Spule, 255 = keine Spule aktiv.
- Nur `humidity_raw` liefert eine prozentuale Feuchte. Sonst wird die gemeldete Feuchtestufe (umgekehrt für 1 = trocken, 5 = feucht) angezeigt, keine Schätzung in Prozent.
- `info` ist ein hexadezimales Bitfeld: Modell in Bits 0–3, Trocknungsphase in Bits 4–7. `dry_time` ist die gemeldete Restzeit in Minuten. Ein positiver Timer allein beweist keine aktive Trocknung. Nicht alle P1-Firmwarestände liefern diese Werte.
- Einheiten 0–3 mit je vier Slots werden unterstützt; AMS HT und andere Modelle mit abweichender Slotstruktur sind nicht implementiert.

Weitere Protokollreferenz: [AMS-Feldkatalog](https://github.com/ClusterM/open-bamboo-networking/blob/master/research/12.01.03-fields-ams.md), [Feuchtefeld](https://github.com/greghesp/ha-bambulab/issues/1235).

## Druckersteuerung

- MQTT-Topic `device/<serial>/request`, mit `print.pause`, `print.resume`, `print.stop` oder `system.ledctrl` (chamber_light). Diese Befehle können den Developer Mode erfordern; keine Umgehung der Firmware-Autorisierung.
- Nur aktuelle Verbindungen; Druckbefehle sind an geeignete Druckzustände und aktuelle Statusdaten gebunden. Beim Abbrechen wird zusätzlich der erfasste Auftrag mit dem aktuellen Status verglichen.
- Der Abbruch erfordert eine Bestätigung. Es werden keine Befehle für eine spätere Verbindung zwischengespeichert oder automatisch wiederholt.
- Eine MQTT-Übertragung oder ein `result: success` bedeutet noch keine tatsächliche Zustandsänderung. Die App wartet auf eine explizite neue Statusmeldung (`gcode_state` bzw. `lights_report`) und zeigt nach 25 Sekunden ohne Bestätigung einen Hinweis. Beim Verbindungsverlust wird ein ausstehender Befehl als unbestätigt gekennzeichnet.
- Sicherheitsfunktionen des Druckers und Firmwareentscheidungen bleiben unverändert. Die App ist kein Not-Aus.

## Benachrichtigungen

1. Unter Einstellungen den Schalter **Benachrichtigungen** aktivieren und Android die Berechtigung erteilen.
2. Die dauerhafte, geräuschlose Statusbenachrichtigung zeigt an, dass die lokale Überwachung aktiv ist. Über **Beenden** oder den Schalter lässt sie sich jederzeit stoppen.
3. Druckende wird beim Übergang eines zuvor beobachteten aktiven Drucks zu `FINISH` gemeldet. Ein alter FINISH-Status beim Start erzeugt keinen Alarm. `FAILED` kann auf P1 auch Abbruch bedeuten, daher wird dies entsprechend bezeichnet. Neue `print_error`-Codes und HMS-Meldungen der Stufen 1/2 erzeugen Fehlerbenachrichtigungen. Wiederholte identische Statusmeldungen werden nicht erneut gemeldet.
4. Android bietet getrennte Benachrichtigungskanäle für Druckende, Fehler und Überwachungsstatus. Nur im Debug-Build (Android Studio) lassen sich in den App-Einstellungen Druckende und Fehler unabhängig vom Drucker testen. Der Hintergrundtest erzeugt nach 15 Sekunden im laufenden Dienst eine klar gekennzeichnete Testmeldung (kein MQTT-Ereignis); währenddessen kann das App-Fenster geschlossen werden. In der Release-APK werden diese drei Testschaltflächen nicht angezeigt. Den Überwachungsstatus in der Benachrichtigungsleiste kontrollieren.

Die Activity und der Foreground Service vom Typ `connectedDevice` teilen sich einen prozesslokalen MQTT-Client. Der Dienst arbeitet nur nach Opt-in; kein Cloud-Dienst, kein zusätzlicher Kamera-Stream und keine automatische Wiederholung von Druckbefehlen. Er startet nicht nach einem Geräte-Neustart automatisch. Android kann den aktiven Dienst nach einem systembedingten Prozessverlust wiederherstellen (START_STICKY); dabei wird die zuvor gespeicherte Freigabe und Druckerkonfiguration erneut geprüft. Bewusstes Beenden des Dienstes und Androids erzwungener App-Stopp bleiben wirksam. Bei Prozessverlust oder WLAN-Ausfall können zwischenzeitliche Ereignisse fehlen. Insbesondere Xiaomi/HyperOS kann eine Ausnahme von Akku-Einschränkungen benötigen; die App-Einstellungen bieten einen direkten Zugang zu den Android-App-Informationen. Das System entscheidet, ob und wann der Dienst wiederhergestellt wird. **Hinweis zu HyperOS 4:** Beim einzelnen Wegwischen der App blieb die Überwachungsbenachrichtigung im praktischen Test erhalten. Beim Schließen aller Apps über das X wurde auch der Dienst beendet. In diesem Fall die App erneut öffnen und den Überwachungsstatus prüfen. Android 13+ verlangt die Benachrichtigungsberechtigung. Der Dienst erfüllt die Berechtigungen für connectedDevice unter Android 14+.



