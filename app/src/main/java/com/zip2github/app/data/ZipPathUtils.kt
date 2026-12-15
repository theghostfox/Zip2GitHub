package com.zip2github.app.data

import java.util.Locale

object ZipPathUtils {

    private val repoNameRegex = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val ignoredFileNames = setOf(".DS_Store", "Thumbs.db", "desktop.ini")
    private val executableBaseNames = setOf("gradlew", "mvnw")

    /**
     * Erzeugt aus einem Dateinamen (z.B. "Mein Projekt v1.zip") einen gültigen GitHub-Repo-Namen.
     */
    fun sanitizeRepoName(rawName: String): String {
        val withoutExt = rawName
            .trim()
            .removeSuffix(".zip")
            .removeSuffix(".ZIP")
            .trim()
        val replaced = withoutExt
            .replace(Regex("[^A-Za-z0-9._-]+"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-', '.', '_')
        return replaced.take(100).ifBlank { "mein-projekt" }
    }

    fun isValidRepoName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        return repoNameRegex.matches(name)
    }

    fun isValidBranchName(branch: String): Boolean {
        val trimmed = branch.trim()
        if (trimmed.isBlank()) return false
        if (trimmed.startsWith("/") || trimmed.endsWith("/") || trimmed.endsWith(".lock")) return false
        if (trimmed.contains("..") || trimmed.contains(" ") || trimmed.contains("~") ||
            trimmed.contains("^") || trimmed.contains(":") || trimmed.contains("?") ||
            trimmed.contains("*") || trimmed.contains("[") || trimmed.contains("\\")
        ) {
            return false
        }
        return true
    }

    /**
     * Normalisiert ZIP-Pfade und blockiert Path-Traversal (Zip-Slip).
     * Gibt null zurück, wenn der Pfad unsicher oder leer ist.
     */
    fun normalizeZipEntryPath(rawPath: String): String? {
        if (rawPath.contains('\u0000')) return null
        val unified = rawPath.replace('\\', '/').trimStart('/')
        if (unified.isBlank() || unified.endsWith("/")) return null

        val segments = unified.split('/')
        val cleanSegments = mutableListOf<String>()
        for (segment in segments) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> return null
                else -> cleanSegments.add(segment)
            }
        }
        if (cleanSegments.isEmpty()) return null
        return cleanSegments.joinToString("/")
    }

    /**
     * Filtert typische System-Mülldateien (macOS/Windows) und optional .git-Metadaten.
     */
    fun shouldIgnorePath(normalizedPath: String, ignoreGitDir: Boolean): Boolean {
        val segments = normalizedPath.split('/')
        if (segments.any { it == "__MACOSX" }) return true
        if (ignoreGitDir && segments.any { it == ".git" }) return true
        val fileName = segments.lastOrNull() ?: return true
        if (fileName in ignoredFileNames) return true
        if (fileName.startsWith("._")) return true
        return false
    }

    /**
     * Erkennt, ob alle Pfade unter genau einem gemeinsamen Oberordner liegen
     * (z.B. "projekt-main/README.md", "projekt-main/src/App.kt").
     */
    fun detectCommonRootFolder(paths: List<String>): String? {
        if (paths.isEmpty()) return null
        var commonRoot: String? = null
        for (path in paths) {
            val slashIdx = path.indexOf('/')
            if (slashIdx <= 0) {
                return null
            }
            val root = path.substring(0, slashIdx)
            if (commonRoot == null) {
                commonRoot = root
            } else if (commonRoot != root) {
                return null
            }
        }
        return commonRoot
    }

    fun stripRootFolder(path: String, rootFolder: String?): String {
        if (rootFolder.isNullOrBlank()) return path
        val prefix = "$rootFolder/"
        return if (path.startsWith(prefix) && path.length > prefix.length) {
            path.removePrefix(prefix)
        } else {
            path
        }
    }

    /**
     * Setzt Git-Dateirechte 100755 für ausführbare Skripte (z.B. gradlew, *.sh),
     * damit GitHub Actions Workflows ohne chmod-Fehler durchlaufen.
     */
    fun detectGitFileMode(path: String): String {
        val fileName = path.substringAfterLast('/')
        return if (fileName in executableBaseNames || fileName.endsWith(".sh", ignoreCase = true)) {
            "100755"
        } else {
            "100644"
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Unbekannt"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.GERMANY, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.GERMANY, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.GERMANY, "%.2f GB", gb)
    }
}
