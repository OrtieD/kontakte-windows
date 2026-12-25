# Kontakte für Android-Tablets

Android-Fassung der Windows-App „Kontakte“. Gleiche Oberfläche, gleicher iCloud-Abgleich (CardDAV), angepasst für Touch.

## Aufbau
- `app/src/main/assets/www/`: Oberfläche. `app.js`, `vcard.js`, `carddav.js`, `styles.css`, `index.html` stammen aus der Windows-App 1.1.4 und sind angepasst;
  `android.css` (Touch-Größen, Hochformat) und `android-api.js` (Ersatz für `preload.js`) sind neu.
- `MainActivity.java`: Hülle mit WebView, Netzwerk (OkHttp, weil Android sonst kein PROPFIND/REPORT kann), Dateiauswahl, Teilen.
- `Store.java`: Kontaktdaten, 14 tägliche Sicherungen, iCloud-Passwort (AES-Schlüssel im Android-Keystore).

## Bauen
JDK 17+, Android SDK 35, Gradle 8.14: `gradle assembleRelease`
Für eine Version, die sich über die installierte App legen lässt, müssen `signing.properties` und `kontakte-android.jks` in diesem Ordner liegen
und `versionCode` in `app/build.gradle` muss erhöht werden.

## Abweichungen von Windows 1.1.4
- Offline gelöschte Kontakte bleiben zur Löschung vorgemerkt, bis iCloud sie bestätigt.
- Meldet iCloud ein leeres Adressbuch, wird nichts gelöscht, sondern ein Fehler angezeigt.

Die Schrift Inter steht unter der SIL Open Font License (`inter-LICENSE.txt`).
