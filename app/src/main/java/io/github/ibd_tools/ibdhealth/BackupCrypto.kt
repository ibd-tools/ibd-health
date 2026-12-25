package io.github.ibd_tools.ibdhealth

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password encryption for backup files. Pure (no Android), streaming, so that large scans never sit in memory as a whole.
 *
 * Header: magic (16 bytes), PBKDF2-HMAC-SHA256 iterations (int), salt (16), nonce prefix (7).
 * Then chunks of up to 1 MiB, each AES-256-GCM with nonce = prefix | chunk number (4) | 1 for the last chunk, else 0;
 * the header is authenticated with every chunk. Changed, swapped or missing chunks are therefore detected.
 */
object BackupCrypto {
    val MAGIC = "IBDHEALTH-ENC-1\n".toByteArray(Charsets.US_ASCII)
    const val ITERATIONS = 600_000
    const val MIN_PASSWORD = 8
    private const val MAX_ITERATIONS = 10_000_000
    private const val CHUNK = 1 shl 20
    private const val TAG = 16
    private const val PREFIX = 7

    /** Wrong password or changed header/first chunk (cannot be told apart). */
    class WrongPassword : Exception("wrong password")
    class Damaged(detail: String) : java.io.IOException(detail)

    fun isEncrypted(head: ByteArray): Boolean = head.size >= MAGIC.size && head.copyOf(MAGIC.size).contentEquals(MAGIC)

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        // The same password may be typed with composed or decomposed umlauts
        val spec = PBEKeySpec(Normalizer.normalize(password, Normalizer.Form.NFC).toCharArray(), salt, iterations, 256)
        try { return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES") }
        finally { spec.clearPassword() }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, header: ByteArray, prefix: ByteArray, n: Int, last: Boolean): Cipher {
        val iv = java.nio.ByteBuffer.allocate(12).put(prefix).putInt(n).put(if (last) 1 else 0).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG * 8, iv)); updateAAD(header) }
    }

    /** Stream that encrypts into [out]; only [OutputStream.close] writes the final chunk (and closes [out]). */
    fun encrypt(out: OutputStream, password: String, iterations: Int = ITERATIONS): OutputStream {
        require(password.isNotEmpty())
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes); val prefix = ByteArray(PREFIX).also(rnd::nextBytes)
        val header = ByteArrayOutputStream().also { b -> DataOutputStream(b).run { write(MAGIC); writeInt(iterations); write(salt); write(prefix) } }.toByteArray()
        val key = key(password, salt, iterations)
        out.write(header)
        return object : OutputStream() {
            private val buf = ByteArray(CHUNK); private var len = 0; private var n = 0; private var closed = false
            private fun flushChunk(last: Boolean) { out.write(cipher(Cipher.ENCRYPT_MODE, key, header, prefix, n++, last).doFinal(buf, 0, len)); len = 0 }
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, count: Int) {
                var o = off; var left = count
                while (left > 0) {
                    if (len == CHUNK) flushChunk(false)
                    val k = minOf(left, CHUNK - len)
                    System.arraycopy(b, o, buf, len, k); len += k; o += k; left -= k
                }
            }
            override fun close() { if (!closed) { closed = true; try { flushChunk(true); out.flush() } finally { out.close() } } }
        }
    }

    /** Decrypting stream; only fully checked chunks are handed out. Throws [WrongPassword] or [Damaged]. */
    fun decrypt(input: InputStream, password: String): InputStream {
        val d = DataInputStream(input)
        val header = ByteArray(MAGIC.size + 4 + 16 + PREFIX)
        try { d.readFully(header) } catch (e: EOFException) { throw Damaged("header") }
        if (!isEncrypted(header)) throw Damaged("magic")
        val b = java.nio.ByteBuffer.wrap(header, MAGIC.size, header.size - MAGIC.size)
        val iterations = b.int
        if (iterations !in 1..MAX_ITERATIONS) throw Damaged("iterations")
        val salt = ByteArray(16).also { b.get(it) }; val prefix = ByteArray(PREFIX).also { b.get(it) }
        val key = key(password, salt, iterations)
        val src = PushbackInputStream(input, 1)
        return object : InputStream() {
            private val enc = ByteArray(CHUNK + TAG); private var plain = ByteArray(0); private var pos = 0; private var n = 0; private var last = false
            private fun next(): Boolean {
                if (last) return false
                var len = 0
                while (len < enc.size) { val k = src.read(enc, len, enc.size - len); if (k < 0) break; len += k }
                val peek = if (len == enc.size) src.read() else -1
                if (peek >= 0) src.unread(peek)
                last = peek < 0
                plain = try { cipher(Cipher.DECRYPT_MODE, key, header, prefix, n, last).doFinal(enc, 0, len) }
                    catch (e: GeneralSecurityException) { if (n == 0) throw WrongPassword() else throw Damaged("chunk $n") }
                n++; pos = 0
                return true
            }
            override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos == plain.size) if (!next()) return -1
                val k = minOf(len, plain.size - pos)
                System.arraycopy(plain, pos, b, off, k); pos += k
                return k
            }
            override fun close() = src.close()
        }
    }
}
