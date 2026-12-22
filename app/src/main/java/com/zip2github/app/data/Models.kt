package com.zip2github.app.data

import android.net.Uri
import java.io.File

data class GitHubUser(
    val login: String,
    val displayName: String,
    val htmlUrl: String
)

data class GitHubRepo(
    val name: String,
    val fullName: String,
    val owner: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val description: String,
    val htmlUrl: String,
    val updatedAt: String
)

data class GitHubBranch(
    val name: String,
    val sha: String
)

data class GitHubActionsPublicKey(
    val keyId: String,
    val keyBase64: String
)

data class SigningKeystoreRecord(
    val id: String,
    val label: String,
    val alias: String,
    val storePassword: String,
    val keyPassword: String,
    val keystoreBase64: String,
    val sha256Fingerprint: String,
    val sha1Fingerprint: String,
    val subjectDn: String,
    val keyAlgorithm: String,
    val createdAtEpochMs: Long,
    val validUntilEpochMs: Long
)

data class KeystoreGenerationConfig(
    val label: String,
    val alias: String,
    val password: String,
    val commonName: String,
    val organization: String = "",
    val organizationalUnit: String = "",
    val countryCode: String = "DE",
    val validityYears: Int = 30,
    val keySizeBits: Int = 4096
)

data class SigningSecretsUploadResult(
    val repoFullName: String,
    val repoUrl: String,
    val secretsUrl: String,
    val keystoreLabel: String,
    val uploadedSecretNames: List<String>
)

data class ZipEntryMeta(
    val originalPath: String,
    val sizeBytes: Long
)

data class ZipInspectionResult(
    val uri: Uri,
    val displayName: String,
    val archiveSizeBytes: Long,
    val entries: List<ZipEntryMeta>,
    val detectedRootFolder: String?,
    val skippedCount: Int,
    val oversizedFiles: List<String>
) {
    val totalFiles: Int get() = entries.size
    val totalUncompressedBytes: Long get() = entries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
}

/** Dateien, die ein vollständiges Ersetzen aus dem Ziel-Branch entfernen würde. */
data class DeletionPreview(
    val paths: List<String>,
    /** true, wenn das Repo zu groß für eine vollständige Liste ist. */
    val isIncomplete: Boolean
)

data class StagedFile(
    val repoPath: String,
    val file: File,
    val sizeBytes: Long,
    val gitMode: String
)

data class StagingExtraction(
    val stagingDir: File,
    val files: List<StagedFile>
) {
    fun cleanup() {
        runCatching { stagingDir.deleteRecursively() }
    }
}

enum class UploadMode {
    CREATE_NEW,
    UPDATE_EXISTING
}

enum class UpdateStrategy {
    REPLACE_ALL,
    MERGE_KEEP_EXISTING
}

data class UploadConfig(
    val mode: UploadMode,
    val owner: String,
    val repoName: String,
    val description: String,
    val isPrivate: Boolean,
    val branch: String,
    val commitMessage: String,
    val updateStrategy: UpdateStrategy,
    val createRelease: Boolean,
    val releaseTag: String,
    val releaseTitle: String,
    val signingKeystore: SigningKeystoreRecord? = null
)

data class UploadProgress(
    val stage: String,
    val detail: String,
    val fraction: Float,
    val logLine: String? = null,
    /** Gesetzt, sobald ein neues Repository auf GitHub existiert. */
    val createdRepoFullName: String? = null,
    /** Gesetzt, sobald ein Commit im Ziel-Branch sichtbar ist. */
    val publishedCommitSha: String? = null
)

data class UploadResult(
    val repoFullName: String,
    val repoUrl: String,
    val commitSha: String,
    val commitUrl: String,
    val branch: String,
    val uploadedFileCount: Int,
    val releaseUrl: String? = null,
    val releaseWarning: String? = null,
    val signingSecretsUploaded: Boolean = false,
    val signingSecretsWarning: String? = null,
    val noChanges: Boolean = false
)
