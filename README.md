# Kontakte – Apple-Kontakte-Nachbau für Windows (Electron) und Android-Tablets

Fertige Versionen: [Releases](https://github.com/OrtieD/kontakte-windows/releases). Der Quellcode der Android-App liegt in [`android/`](android/README.md).
Alles Folgende beschreibt die Windows-App.

## Starten (Entwicklung)
    npm install
    npm start

## Windows-Build (auf einem Windows-PC)
    npm install
    npx electron-builder --win nsis portable
Ergebnis in `dist/`: Installer + portable .exe.
(Auf Mac/Linux ist für den Windows-Installer Wine nötig; ohne Wine: `npx electron-builder --win dir`.)

## Änderungen
- 1.1.5: Offline gelöschte Kontakte kommen beim nächsten Abgleich nicht mehr aus iCloud zurück.
- 1.1.4: roter Knopf „+ Neuer Kontakt“.

## Daten
`%APPDATA%\Kontakte\contacts.json`, tägliche Sicherungen in `backups\` (14 Tage).

## Tastenkürzel
Strg+N neu · Strg+E bearbeiten/fertig · Strg+F suchen · Strg+I importieren · Strg+A alle · Entf löschen · ↑/↓ · Esc

## iCloud-Synchronisierung (ab 1.1)
Sidebar unten „iCloud nicht verbunden“ anklicken → Apple-ID + app-spezifisches Passwort.
Abgleich per CardDAV (contacts.icloud.com) in beide Richtungen: beim Start, alle 5 Min., 4 s nach jeder Änderung.
Gruppen werden als Apple-Gruppenkarten übertragen; unbekannte Apple-Felder (Verwandte, Social-Profile …) bleiben erhalten.
Konflikte: neuere Änderung gewinnt. Favoriten bleiben lokal. Passwort per Windows-DPAPI (safeStorage) verschlüsselt in `%APPDATA%\Kontakte\icloud.json`.
