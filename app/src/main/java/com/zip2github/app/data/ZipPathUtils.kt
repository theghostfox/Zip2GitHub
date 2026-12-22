package com.zip2github.app.data

import java.util.Locale

object ZipPathUtils {

    private val repoNameRegex = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val ignoredFileNames = setOf(".DS_Store", "Thumbs.db", "desktop.ini")
    private val executableBaseNames = setOf("gradlew", "mvnw")

    private val sensitiveFileNames = setOf(
        ".env", ".netrc", ".git-credentials", "local.properties", "keystore.properties", "key.properties",
        "signing.properties", "credentials.json", "zugangsdaten.txt", "id_rsa", "id_ed25519", "id_ecdsa", "id_dsa"
    )
    private val sensitiveExtensions = listOf(".jks", ".keystore", ".p12", ".pfx", ".pem", ".key")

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

    fun sanitizeFileSlug(rawName: String): String {
        return rawName
            .trim()
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-', '.', '_')
            .take(60)
            .ifBlank { "release-key" }
    }

    fun isValidRepoName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        return repoNameRegex.matches(name)
    }

    /** Entspricht den Regeln von `git check-ref-format --branch`. */
    fun isValidBranchName(branch: String): Boolean {
        val name = branch.trim()
        if (name.isEmpty() || name == "@" || name.startsWith("-") || name.endsWith(".")) return false
        if (name.contains("..") || name.contains("@{")) return false
        if (name.any { it.code <= 0x20 || it.code == 0x7F || it in "~^:?*[\\" }) return false
        return name.split('/').none { it.isEmpty() || it.startsWith(".") || it.endsWith(".lock") }
    }

    /** Dateien, die typischerweise Passwörter oder private Schlüssel enthalten. */
    fun isSensitivePath(path: String): Boolean {
        val name = path.substringAfterLast('/').lowercase(Locale.US)
        if (name == "debug.keystore") return false // öffentliches Standard-Passwort, oft absichtlich dabei
        if (name in sensitiveFileNames) return true
        if (name.startsWith(".env.")) {
            return listOf("example", "sample", "template", "dist").none { name.endsWith(it) }
        }
        return sensitiveExtensions.any { name.endsWith(it) }
    }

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

    fun shouldIgnorePath(normalizedPath: String, ignoreGitDir: Boolean): Boolean {
        val segments = normalizedPath.split('/')
        if (segments.any { it == "__MACOSX" }) return true
        if (ignoreGitDir && segments.any { it == ".git" }) return true
        val fileName = segments.lastOrNull() ?: return true
        if (fileName in ignoredFileNames) return true
        if (fileName.startsWith("._")) return true
        return false
    }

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
