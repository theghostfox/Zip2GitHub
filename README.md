# Zip2GitHub v1.2.0 (Android App)

Mit **Zip2GitHub** lädst du beliebige `.zip`-Dateien direkt vom Android-Smartphone als neues oder aktualisiertes GitHub-Repository hoch **und** erstellst, verwaltest, sicherst und bindest eigene **Android-Release-Keystores** direkt in GitHub Actions Secrets ein – komplett ohne PC.

## Features

### 1. ZIP → GitHub Upload
- **Neues Repository erstellen** oder **bestehendes Repository updaten** (Mirror oder Merge) in einem einzigen sauberen Atomic-Commit über die GitHub Git Data API.
- **Smart ZIP-Handling**: Entfernt optional einen gemeinsamen Oberordner, ignoriert `__MACOSX/`, `.DS_Store`, `.git/`, setzt automatisch ausführbare Rechte (`100755`) für `gradlew`/`*.sh` und schützt gegen Zip-Slip.
- **Rückfrage vor riskanten Schritten**: Warnt vor vertraulichen Dateien im ZIP (`.env`, Keystores, private Schlüssel), zeigt beim vollständigen Ersetzen, welche Dateien im Repo gelöscht werden, und fragt nach, bevor vorhandene Signing-Secrets ersetzt werden.
- **Sparsam & zuverlässig**: Unveränderte Dateien werden nur referenziert, Textdateien gesammelt übertragen, GitHub-Rate-Limits eingehalten und alle Prüfsummen vor dem Veröffentlichen verglichen. Identischer Inhalt erzeugt keinen leeren Commit.
- **Läuft im Hintergrund weiter**: Mit Benachrichtigung und sauberem Abbruch.
- **Direktes GitHub Release**: Erstellt optional direkt ein Tag + Release.
- **App-Signierung beim Upload einbinden**: Lädt optional alle 4 Keystore-Secrets **vor** dem Branch-Push hoch, sodass ein automatisch getriggerter APK-Build-Workflow sofort signiert baut.

### 2. App-Signierung & Keystore-Tresor
- **On-Device Keystore-Generator**: Erzeugt standardkonforme **PKCS#12** Android-Release-Keystores (RSA-4096 oder RSA-2048, SHA256withRSA, 1–100 Jahre Gültigkeit) mit kryptografisch sicheren Passwörtern.
- **Import bestehender Keystores**: Bestehende `.keystore`/`.p12`-Dateien prüfen, SHA-256-Fingerprint auslesen und verschlüsselt im Tresor ablegen.
- **Verschlüsselter Tresor**: Alle gespeicherten Keystores und dein GitHub Token werden lokal per **AES-256-GCM im Android Keystore** verschlüsselt.
- **Zugriffsschutz**: Export, Löschen und Hochladen von Keystores verlangen Biometrie oder Geräte-PIN; der Tresor-Bildschirm ist gegen Screenshots gesperrt.
- **Lokaler Backup-Export**: Exportiert ein fertiges **Backup-ZIP** (`.keystore`, `ZUGANGSDATEN.txt`, `build.gradle.kts`- und GitHub-Actions-Snippets) oder die reine `.keystore`-Datei aufs Gerät.
- **1-Tap GitHub Actions Secrets Upload**: Verschlüsselt lokal mit **Libsodium Sealed Box** (`X25519` + `BLAKE2b-192` + `XSalsa20-Poly1305`) und setzt `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` und `KEY_PASSWORD` direkt im gewünschten GitHub-Repo.

## GitHub Token Scopes
- **`repo`**: Für private & öffentliche Repositories sowie GitHub Actions Secrets.
- **`workflow`**: Falls deine hochgeladenen ZIPs `.github/workflows/*.yml`-Dateien enthalten.

## Wichtig: Umstieg von v1.1.0 oder älter

Die APKs bis v1.1.0 waren mit wechselnden Debug-Schlüsseln signiert. Android lässt deshalb kein direktes Update zu, und **beim Deinstallieren löscht Android den Keystore-Tresor**:

1. In der alten App jeden Keystore über **Backup-ZIP speichern** sichern.
2. Alte App deinstallieren, neue Version installieren.
3. Keystores aus den Backups wieder importieren und den GitHub-Token neu eingeben.

Ab v1.2.0 sind alle Releases mit demselben Schlüssel signiert, Updates lassen sich dann normal installieren.

## Entwickeln & Release bauen

```bash
./gradlew testDebugUnitTest assembleDebug
```

Der Workflow `.github/workflows/android-build.yml` baut bei jedem Push auf `main` und erstellt für `v*`-Tags ein GitHub Release. Releases brauchen die vier Repository-Secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` und `KEY_PASSWORD`; fehlt eines, bricht der Release-Build ab. Am einfachsten setzt du sie mit der App selbst (Tab **Signierung** → **In GitHub-Repo pushen**).

```bash
git tag -a v1.2.0 -m "Release v1.2.0"
git push origin v1.2.0
```
