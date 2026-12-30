# BambuLanControl

Native Android-App für die lokale Überwachung eines BambuLab P1P im LAN-Only-Modus, keine Bambu-Cloud oder sonstige Anmeldung nötig.


## Funktionen

- Optionaler Android-Vordergrunddienst: Benachrichtigung zum Druckende und zu neuen Druckfehlern/ernsten HMS-Meldungen. Die lokale MQTT-Verbindung bleibt auch im Hintergrund erhalten.
- Druckersteuerung: Licht ein/aus, Pause, Fortsetzen und Druckabbruch mit Bestätigungsdialog. Keine weiteren Steuerbefehle.
- Direkte MQTT-Verbindung über TLS zum Drucker, mit automatischer Wiederverbindung.
- Druckzustand, Dateiname, Fortschritt, geschätzte Restzeit, Schichten, Düsen- und Betttemperaturen (Ist/Soll), Lüfter, Geschwindigkeitsmodus und Fehlercode, soweit die Firmware diese Werte meldet.
- AMS-Übersicht: vier Slots pro Einheit, Filamentfarbe, Material und Bezeichnung, aktive Spule, Luftfeuchtigkeit, Temperatur sowie gemeldete Trocknungsphase und Restzeit des AMS 2 Pro, sofern lokal verfügbar.
- JPEG-Liveansicht der optionalen P1P-Kamera mit Vollbild und Ein-/Ausschalter, unabhängig von MQTT. Niedrige Bildrate durch Druckerhardware.
- Verschlüsselte Speicherung der IP-Adresse, Seriennummer und des LAN Access Codes mit Android Keystore (AES-GCM), kein Backup.
- Kamera nur bei sichtbarer App. MQTT bleibt mit aktivierter Hintergrundüberwachung verbunden; sonst wird es beim Verlassen beendet (Socket-Zeitlimits können die Beendigung verzögern).


<img width="415" height="903" alt="image" src="https://github.com/user-attachments/assets/d58ed5bf-7801-42cc-b423-5136e7669ee3" />   <img width="415" height="903" alt="image" src="https://github.com/user-attachments/assets/80ab4128-6cb1-451e-a879-449aa4351eb1" />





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





