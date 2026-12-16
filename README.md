# Zip2GitHub v1.1.0 (Android App)

Mit **Zip2GitHub** lädst du beliebige `.zip`-Dateien direkt vom Android-Smartphone als neues oder aktualisiertes GitHub-Repository hoch **und** erstellst, verwaltest, sicherst und bindest eigene **Android-Release-Keystores** direkt in GitHub Actions Secrets ein – komplett ohne PC.

## Features

### 1. ZIP → GitHub Upload
- **Neues Repository erstellen** oder **bestehendes Repository updaten** (Mirror oder Merge) in einem einzigen sauberen Atomic-Commit über die GitHub Git Data API.
- **Smart ZIP-Handling**: Entfernt optional einen gemeinsamen Oberordner, ignoriert `__MACOSX/`, `.DS_Store`, `.git/`, setzt automatisch ausführbare Rechte (`100755`) für `gradlew`/`*.sh` und schützt gegen Zip-Slip.
- **Direktes GitHub Release**: Erstellt optional direkt ein Tag + Release.
- **App-Signierung beim Upload einbinden**: Lädt optional alle 4 Keystore-Secrets **vor** dem Branch-Push hoch, sodass ein automatisch getriggerter APK-Build-Workflow sofort signiert baut.

### 2. App-Signierung & Keystore-Tresor (Neu in v1.1.0)
- **On-Device Keystore-Generator**: Erzeugt standardkonforme **PKCS#12** Android-Release-Keystores (RSA-4096 oder RSA-2048, SHA256withRSA, 1–100 Jahre Gültigkeit) mit kryptografisch sicheren Passwörtern.
- **Import bestehender Keystores**: Bestehende `.keystore`/`.p12`-Dateien prüfen, SHA-256-Fingerprint auslesen und verschlüsselt im Tresor ablegen.
- **Verschlüsselter Tresor**: Alle gespeicherten Keystores und dein GitHub Token werden lokal per **AES-256-GCM im Android Keystore** verschlüsselt.
- **Lokaler Backup-Export**: Exportiert ein fertiges **Backup-ZIP** (`.keystore`, `ZUGANGSDATEN.txt`, `build.gradle.kts`- und GitHub-Actions-Snippets) oder die reine `.keystore`-Datei aufs Gerät.
- **1-Tap GitHub Actions Secrets Upload**: Verschlüsselt lokal mit **Libsodium Sealed Box** (`X25519` + `BLAKE2b-192` + `XSalsa20-Poly1305`) und setzt `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` und `KEY_PASSWORD` direkt im gewünschten GitHub-Repo.

## GitHub Token Scopes
- **`repo`**: Für private & öffentliche Repositories sowie GitHub Actions Secrets.
- **`workflow`**: Falls deine hochgeladenen ZIPs `.github/workflows/*.yml`-Dateien enthalten.

## Auf GitHub veröffentlichen & APK Release bauen

```bash
unzip Zip2GitHub-v1.1.0-Android-App.zip
cd Zip2GitHub

git add .
git commit -m "Release v1.1.0: Keystore-Generator, Tresor, Backup-Export & GitHub Secrets Upload"
git push origin main

git tag -a v1.1.0 -m "Release v1.1.0"
git push origin v1.1.0
```
