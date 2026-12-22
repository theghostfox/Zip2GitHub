package com.zip2github.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

object ZipProcessor {

    const val MAX_SINGLE_FILE_BYTES: Long = 95L * 1024L * 1024L
    private const val STAGING_PREFIX = "zip_staging_"
    private const val MAX_TOTAL_FILES: Int = 5000

    suspend fun inspectZip(
        context: Context,
        uri: Uri,
        ignoreGitDir: Boolean
    ): ZipInspectionResult = withContext(Dispatchers.IO) {
        val (displayName, archiveSize) = queryUriMetadata(context, uri)
        val entries = mutableListOf<ZipEntryMeta>()
        val oversized = mutableListOf<String>()
        var skipped = 0

        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("ZIP-Datei konnte nicht geöffnet werden.")

        inputStream.use { rawStream ->
            ZipInputStream(BufferedInputStream(rawStream)).use { zis ->
                val buffer = ByteArray(8192)
                var entry = zis.nextEntry
                while (entry != null) {
                    coroutineContext.ensureActive()
                    if (!entry.isDirectory) {
                        val normalized = ZipPathUtils.normalizeZipEntryPath(entry.name)
                        if (normalized == null || ZipPathUtils.shouldIgnorePath(normalized, ignoreGitDir)) {
                            skipped++
                        } else {
                            var measuredSize = entry.size
                            if (measuredSize < 0L) {
                                var count = 0L
                                while (true) {
                                    val read = zis.read(buffer)
                                    if (read <= 0) break
                                    count += read
                                }
                                measuredSize = count
                            }
                            if (measuredSize > MAX_SINGLE_FILE_BYTES) {
                                oversized.add(normalized)
                            }
                            entries.add(ZipEntryMeta(originalPath = normalized, sizeBytes = measuredSize))
                            if (entries.size > MAX_TOTAL_FILES) {
                                throw IllegalStateException("Das ZIP enthält mehr als $MAX_TOTAL_FILES Dateien.")
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        if (entries.isEmpty()) {
            throw IllegalStateException("Keine gültigen Dateien in dieser ZIP-Datei gefunden.")
        }

        val commonRoot = ZipPathUtils.detectCommonRootFolder(entries.map { it.originalPath })
        ZipInspectionResult(
            uri = uri,
            displayName = displayName,
            archiveSizeBytes = archiveSize,
            entries = entries,
            detectedRootFolder = commonRoot,
            skippedCount = skipped,
            oversizedFiles = oversized
        )
    }

    suspend fun extractToStaging(
        context: Context,
        uri: Uri,
        stripRootFolder: Boolean,
        ignoreGitDir: Boolean,
        rootFolderToStrip: String?,
        excludedRepoPaths: Set<String> = emptySet()
    ): StagingExtraction = withContext(Dispatchers.IO) {
        // Reste früherer Uploads entfernen, die das System mitten im Vorgang beendet hat.
        context.cacheDir.listFiles { f -> f.name.startsWith(STAGING_PREFIX) }?.forEach { it.deleteRecursively() }
        val stagingDir = File(context.cacheDir, "$STAGING_PREFIX${System.currentTimeMillis()}")
        if (!stagingDir.mkdirs()) {
            throw IllegalStateException("Temporäres Verzeichnis konnte nicht erstellt werden.")
        }
        val canonicalStagingPrefix = stagingDir.canonicalPath + File.separator
        val stagedFiles = LinkedHashMap<String, StagedFile>()

        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("ZIP-Datei konnte nicht erneut gelesen werden.")

            inputStream.use { rawStream ->
                ZipInputStream(BufferedInputStream(rawStream)).use { zis ->
                    val buffer = ByteArray(16 * 1024)
                    var entry = zis.nextEntry
                    while (entry != null) {
                        coroutineContext.ensureActive()
                        if (!entry.isDirectory) {
                            val normalized = ZipPathUtils.normalizeZipEntryPath(entry.name)
                            if (normalized != null && !ZipPathUtils.shouldIgnorePath(normalized, ignoreGitDir)) {
                                val finalRepoPath = if (stripRootFolder) {
                                    ZipPathUtils.stripRootFolder(normalized, rootFolderToStrip)
                                } else {
                                    normalized
                                }
                                if (finalRepoPath in excludedRepoPaths) {
                                    zis.closeEntry()
                                    entry = zis.nextEntry
                                    continue
                                }

                                val outFile = File(stagingDir, finalRepoPath)
                                if (!outFile.canonicalPath.startsWith(canonicalStagingPrefix)) {
                                    throw SecurityException("Unsicherer Pfad im ZIP erkannt: $finalRepoPath")
                                }
                                outFile.parentFile?.mkdirs()

                                var written = 0L
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val read = zis.read(buffer)
                                        if (read <= 0) break
                                        written += read
                                        if (written > MAX_SINGLE_FILE_BYTES) {
                                            throw IllegalStateException(
                                                "Datei '$finalRepoPath' überschreitet das GitHub-Limit von 95 MB."
                                            )
                                        }
                                        fos.write(buffer, 0, read)
                                    }
                                }

                                val gitMode = ZipPathUtils.detectGitFileMode(finalRepoPath)
                                stagedFiles[finalRepoPath] = StagedFile(
                                    repoPath = finalRepoPath,
                                    file = outFile,
                                    sizeBytes = written,
                                    gitMode = gitMode
                                )
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }

            if (stagedFiles.isEmpty()) {
                throw IllegalStateException("Keine hochladbaren Dateien nach dem Entpacken vorhanden.")
            }

            StagingExtraction(stagingDir = stagingDir, files = stagedFiles.values.toList())
        } catch (e: Exception) {
            runCatching { stagingDir.deleteRecursively() }
            throw e
        }
    }

    private fun queryUriMetadata(context: Context, uri: Uri): Pair<String, Long> {
        var name = "archiv.zip"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }
}
