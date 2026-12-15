# Zip2GitHub (Android App)

Mit **Zip2GitHub** lädst du eine beliebige `.zip`-Datei direkt vom Android-Smartphone aus hoch und erstellst automatisch ein **neues GitHub-Repository** oder **aktualisierst ein bestehendes Repository** in einem einzigen sauberen Atomic-Commit.

## Features

- **Neues Repository erstellen**: Name (automatisch aus dem ZIP vorgeschlagen), Beschreibung, Privat/Öffentlich, Ziel-Branch.
- **Bestehendes Repository updaten**: Eigene Repositories durchsuchen & auswählen, Branch-Auswahl, zwei Update-Strategien:
  - *Vollständig ersetzen (Mirror)* – entfernt veraltete Dateien sauber.
  - *Zusammenführen (Merge)* – behält bestehende Dateien und ergänzt/überschreibt ZIP-Inhalte.
- **Ein einziger sauberer Commit**: Nutzt die GitHub Git Data API (Blobs → Tree → Commit → Ref) statt hunderter Einzel-Commits.
- **Smart ZIP-Handling**:
  - Erkennt und entfernt optional einen gemeinsamen Oberordner (z.B. `mein-projekt/`).
  - Filtert `__MACOSX/`, `.DS_Store`, `Thumbs.db` und optional `.git/`.
  - Setzt automatisch ausführbare Rechte (`100755`) für `gradlew` und `*.sh`.
  - Schützt vor Zip-Slip (Path Traversal) und schont RAM per Staging-Cache.
- **Optionales GitHub Release**: Erstellt auf Wunsch direkt ein Tag + GitHub Release.
- **Sicherheit**: Der GitHub Personal Access Token (PAT) wird lokal per **AES-256-GCM im Android Keystore** verschlüsselt gespeichert.
- **Automatisierter APK-Bau**: Enthält einen fertigen GitHub Actions Workflow (`.github/workflows/android-build.yml`), der automatisch Tests ausführt, direkt installierbare APKs baut und bei Git-Tags (`v*`) ein GitHub Release veröffentlicht.

## GitHub Token Hinweis

Für die App benötigst du einen GitHub Personal Access Token (Classic):
- Scope **`repo`** (für private & öffentliche Repositories).
- Optional Scope **`workflow`**, falls deine ZIP-Dateien `.github/workflows/*.yml`-Dateien enthalten.

## Schnellstart: Auf GitHub veröffentlichen & APK bauen lassen

```bash
# 1. ZIP entpacken und in den Ordner wechseln
cd Zip2GitHub

# 2. Git initialisieren & ersten Commit erstellen
git init -b main
git add .
git commit -m "Initial commit: Zip2GitHub Android App"

# 3. Repo auf GitHub erstellen & pushen (mit GitHub CLI 'gh')
gh repo create Zip2GitHub --public --source=. --remote=origin --push

# 4. Release-Tag setzen -> GitHub Actions baut die APK & erstellt automatisch das Release!
git tag -a v1.0.0 -m "Release v1.0.0"
git push origin v1.0.0
```

Nach ca. 2 Minuten findest du die fertige, direkt installierbare `.apk`-Datei unter **Releases → v1.0.0 → Assets** (und bei jedem Push unter **Actions → Artifacts**).
