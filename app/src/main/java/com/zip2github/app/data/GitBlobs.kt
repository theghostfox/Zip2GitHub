package com.zip2github.app.data

import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FilterOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Base64

internal object GitBlobs {

    private const val MAX_INLINE_BYTES = 256L * 1024L

    /** SHA-1, die Git diesem Dateiinhalt gibt – erlaubt den Abgleich ohne Upload. */
    fun sha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8))
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Inhalt als Text, wenn er byte-genau als JSON-String übertragen werden kann; sonst null
     * (Binärdaten, ungültiges UTF-8, BOM, leer oder zu groß) – dann ist ein Blob-Upload nötig.
     */
    fun inlineTextOrNull(file: File): String? {
        if (file.length() !in 1..MAX_INLINE_BYTES) return null
        val bytes = file.readBytes()
        if (bytes.any { it == 0.toByte() }) return null
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        return text.takeUnless { it.startsWith('\uFEFF') }
    }
}

/** Streamt eine Datei als Base64-JSON, statt sie mehrfach vollständig im Speicher zu halten. */
internal class Base64FileJsonBody(
    private val file: File,
    fields: Map<String, String>
) : RequestBody() {

    private val prefix: ByteArray =
        (JSONObject(fields).toString().dropLast(1) + (if (fields.isEmpty()) "" else ",") + "\"content\":\"")
            .toByteArray(Charsets.UTF_8)
    private val suffix: ByteArray = "\"}".toByteArray(Charsets.UTF_8)

    override fun contentType() = JSON_MEDIA_TYPE

    override fun contentLength(): Long = prefix.size + (file.length() + 2L) / 3L * 4L + suffix.size

    override fun writeTo(sink: BufferedSink) {
        sink.write(prefix)
        // close() schließt die Base64-Ausgabe ab, darf aber den HTTP-Sink nicht schließen.
        val nonClosing = object : FilterOutputStream(sink.outputStream()) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() = flush()
        }
        Base64.getEncoder().wrap(nonClosing).use { encoder ->
            file.inputStream().use { it.copyTo(encoder, 48 * 1024) }
        }
        sink.write(suffix)
    }
}
