package de.irondrax.officedrax

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Kennwortschutz von DOCX/XLSX/PPTX nach [MS-OFFCRYPTO]: Die ganze Datei wird verschlüsselt und in
 * ein [Cfb] gelegt. Lesen: „Agile“ (Office 2010 und neuer) und „Standard“ (Office 2007);
 * Schreiben: Agile mit AES-256 und SHA-512, wie Microsoft Office selbst.
 */
object OfficeCrypto {
    private val VERIFIER_INPUT = hex("fea7d2763b4b9e79")
    private val VERIFIER_VALUE = hex("d7aa0f6d3061344e")
    private val KEY_VALUE = hex("146e0be7abacd0d6")
    private val HMAC_KEY = hex("5fb2ad010cb9e1f6")
    private val HMAC_VALUE = hex("a0677f02b22c8433")
    private const val SEGMENT = 4096
    private const val SPIN = 100_000

    fun isProtected(cfb: Cfb): Boolean = cfb.has("EncryptionInfo") && cfb.has("EncryptedPackage")

    /** Entschlüsselter Inhalt oder null, wenn das Kennwort falsch ist. */
    fun decrypt(data: ByteArray, password: String): ByteArray? {
        val cfb = Cfb.open(data)
        val info = cfb.read("EncryptionInfo") ?: throw IOException("EncryptionInfo fehlt")
        val pkg = cfb.read("EncryptedPackage") ?: throw IOException("EncryptedPackage fehlt")
        if (info.size < 8 || pkg.size < 8) throw IOException("Datei beschädigt")
        val b = ByteBuffer.wrap(info).order(ByteOrder.LITTLE_ENDIAN)
        val major = b.getShort(0).toInt()
        val minor = b.getShort(2).toInt()
        return when {
            major == 4 && minor == 4 -> agile(String(info, 8, info.size - 8, Charsets.UTF_8), pkg, password)
            minor == 2 && major in 2..4 -> standard(b, pkg, password)
            else -> throw IOException("Unbekannte Verschlüsselung ($major.$minor)")
        }
    }

    // ------------------------------------------------------------------ Agile

    private fun attributes(xml: String, tag: String): Map<String, String> {
        val body = Regex("<(?:\\w+:)?$tag\\b([^>]*)>").find(xml)?.groupValues?.get(1) ?: throw IOException("$tag fehlt")
        return Regex("(\\w+)\\s*=\\s*\"([^\"]*)\"").findAll(body).associate { it.groupValues[1] to it.groupValues[2] }
    }

    private class Params(a: Map<String, String>) {
        val salt: ByteArray = Base64.getDecoder().decode(a.getValue("saltValue"))
        val block = a.getValue("blockSize").toInt()
        val keyBytes = a.getValue("keyBits").toInt() / 8
        val hashBytes = a.getValue("hashSize").toInt()
        val hash = when (val h = a.getValue("hashAlgorithm").uppercase()) {
            "SHA1", "SHA-1" -> "SHA-1"
            "SHA256", "SHA-256" -> "SHA-256"
            "SHA384", "SHA-384" -> "SHA-384"
            "SHA512", "SHA-512" -> "SHA-512"
            else -> throw IOException("Unbekanntes Verfahren $h")
        }

        init {
            if (a["cipherAlgorithm"] != "AES" || a["cipherChaining"] != "ChainingModeCBC" || block != 16) {
                throw IOException("Unbekannte Verschlüsselung ${a["cipherAlgorithm"]}")
            }
        }
    }

    private fun agile(xml: String, pkg: ByteArray, password: String): ByteArray? {
        val key = Params(attributes(xml, "keyData"))
        val attrs = attributes(xml, "encryptedKey")
        val p = Params(attrs)
        val spin = attrs.getValue("spinCount").toInt()
        if (spin !in 0..10_000_000) throw IOException("Datei beschädigt")
        fun b64(name: String) = Base64.getDecoder().decode(attrs.getValue(name))

        val base = spinHash(p.hash, p.salt, password, spin)
        val iv = fit(p.salt, p.block)
        fun open(name: String, blockKey: ByteArray) =
            aes(Cipher.DECRYPT_MODE, fit(digest(p.hash, base, blockKey), p.keyBytes), iv, b64(name))

        val input = open("encryptedVerifierHashInput", VERIFIER_INPUT)
        val expected = open("encryptedVerifierHashValue", VERIFIER_VALUE)
        if (!MessageDigest.isEqual(digest(p.hash, input.copyOf(p.salt.size)), expected.copyOf(p.hashBytes))) return null
        val secret = open("encryptedKeyValue", KEY_VALUE).copyOf(key.keyBytes)

        val size = packageSize(pkg)
        val out = ByteArrayOutputStream(size)
        var at = 8
        var i = 0
        while (at < pkg.size && out.size() < size) {
            val n = minOf(SEGMENT, pkg.size - at) / 16 * 16
            if (n == 0) break
            val segIv = fit(digest(key.hash, key.salt, le32(i++)), key.block)
            val plain = aes(Cipher.DECRYPT_MODE, secret, segIv, pkg.copyOfRange(at, at + n))
            out.write(plain, 0, minOf(plain.size, size - out.size()))
            at += n
        }
        if (out.size() != size) throw IOException("Datei unvollständig")
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ Standard (Office 2007)

    private fun standard(b: ByteBuffer, pkg: ByteArray, password: String): ByteArray? {
        val headerSize = b.getInt(8)
        val algId = b.getInt(12 + 8)
        val keyBytes = (b.getInt(12 + 16).takeIf { it > 0 } ?: 128) / 8
        if (algId !in 0x660E..0x6610) throw IOException("Unbekannte Verschlüsselung")
        val v = 12 + headerSize
        val raw = b.array()
        val salt = raw.copyOfRange(v + 4, v + 20)
        val verifier = raw.copyOfRange(v + 20, v + 36)
        val verifierHash = raw.copyOfRange(v + 40, v + 72)
        val h = digest("SHA-1", spinHash("SHA-1", salt, password, 50_000), le32(0))
        fun half(fill: Int) = digest("SHA-1", ByteArray(64) { i -> (fill xor (if (i < h.size) h[i].toInt() else 0)).toByte() })
        val key = (half(0x36) + half(0x5C)).copyOf(keyBytes)
        val cipher = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES")) }
        val expected = cipher.doFinal(verifierHash).copyOf(20)
        if (!MessageDigest.isEqual(digest("SHA-1", cipher.doFinal(verifier)), expected)) return null
        val size = packageSize(pkg)
        val plain = cipher.doFinal(pkg, 8, (pkg.size - 8) / 16 * 16)
        if (plain.size < size) throw IOException("Datei unvollständig")
        return plain.copyOf(size)
    }

    // ------------------------------------------------------------------ Verschlüsseln

    fun encrypt(plain: ByteArray, password: String, random: SecureRandom = SecureRandom()): ByteArray {
        fun bytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
        val hash = "SHA-512"
        val keySalt = bytes(16)
        val pwSalt = bytes(16)
        val secret = bytes(32)
        val verifier = bytes(16)
        val hmacKey = bytes(64)

        // Datei in Blöcken zu 4096 Bytes, jeder mit eigenem Startwert
        val stream = ByteArrayOutputStream(plain.size + 64)
        stream.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(plain.size.toLong()).array(), 0, 8)
        var at = 0
        var i = 0
        while (at < plain.size) {
            val n = minOf(SEGMENT, plain.size - at)
            val seg = plain.copyOfRange(at, at + n).copyOf((n + 15) / 16 * 16)
            val enc = aes(Cipher.ENCRYPT_MODE, secret, fit(digest(hash, keySalt, le32(i++)), 16), seg)
            stream.write(enc, 0, enc.size)
            at += n
        }
        val pkg = stream.toByteArray()

        fun sealIntegrity(blockKey: ByteArray, value: ByteArray) =
            b64(aes(Cipher.ENCRYPT_MODE, secret, fit(digest(hash, keySalt, blockKey), 16), value))
        val mac = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(hmacKey, "HmacSHA512")) }.doFinal(pkg)

        val base = spinHash(hash, pwSalt, password, SPIN)
        fun seal(blockKey: ByteArray, value: ByteArray) =
            b64(aes(Cipher.ENCRYPT_MODE, fit(digest(hash, base, blockKey), 32), pwSalt, value))

        val common = "blockSize=\"16\" keyBits=\"256\" hashSize=\"64\" cipherAlgorithm=\"AES\" " +
            "cipherChaining=\"ChainingModeCBC\" hashAlgorithm=\"SHA512\""
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n" +
            "<encryption xmlns=\"http://schemas.microsoft.com/office/2006/encryption\" " +
            "xmlns:p=\"http://schemas.microsoft.com/office/2006/keyEncryptor/password\" " +
            "xmlns:c=\"http://schemas.microsoft.com/office/2006/keyEncryptor/certificate\">" +
            "<keyData saltSize=\"16\" $common saltValue=\"${b64(keySalt)}\"/>" +
            "<dataIntegrity encryptedHmacKey=\"${sealIntegrity(HMAC_KEY, hmacKey)}\" " +
            "encryptedHmacValue=\"${sealIntegrity(HMAC_VALUE, mac)}\"/>" +
            "<keyEncryptors><keyEncryptor uri=\"http://schemas.microsoft.com/office/2006/keyEncryptor/password\">" +
            "<p:encryptedKey spinCount=\"$SPIN\" saltSize=\"16\" $common saltValue=\"${b64(pwSalt)}\" " +
            "encryptedVerifierHashInput=\"${seal(VERIFIER_INPUT, verifier)}\" " +
            "encryptedVerifierHashValue=\"${seal(VERIFIER_VALUE, digest(hash, verifier))}\" " +
            "encryptedKeyValue=\"${seal(KEY_VALUE, secret)}\"/>" +
            "</keyEncryptor></keyEncryptors></encryption>"
        val info = byteArrayOf(4, 0, 4, 0, 0x40, 0, 0, 0) + xml.toByteArray(Charsets.UTF_8)
        return Cfb.write(listOf(dataSpaces(), Cfb.Node("EncryptionInfo", info), Cfb.Node("EncryptedPackage", pkg)))
    }

    /** Beschreibung „dieser Strom ist verschlüsselt“ – Microsoft Office erwartet sie. */
    private fun dataSpaces(): Cfb.Node {
        fun le(vararg v: Int) = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()
        fun text(s: String): ByteArray {
            val b = s.toByteArray(Charsets.UTF_16LE)
            return le(b.size) + b.copyOf((b.size + 3) / 4 * 4)
        }
        val versions = le(1, 1, 1)
        val entry = le(1, 0) + text("EncryptedPackage") + text("StrongEncryptionDataSpace")
        val id = le(1) + text("{FF9A3F03-56EF-4613-BDD5-5A41C1D07246}")
        return Cfb.Node(
            "\u0006DataSpaces",
            children = listOf(
                Cfb.Node("Version", text("Microsoft.Container.DataSpaces") + versions),
                Cfb.Node("DataSpaceMap", le(8, 1, entry.size + 4) + entry),
                Cfb.Node("DataSpaceInfo", children = listOf(Cfb.Node("StrongEncryptionDataSpace", le(8, 1) + text("StrongEncryptionTransform")))),
                Cfb.Node(
                    "TransformInfo",
                    children = listOf(
                        Cfb.Node(
                            "StrongEncryptionTransform",
                            children = listOf(
                                Cfb.Node(
                                    "\u0006Primary",
                                    le(id.size + 4) + id + text("Microsoft.Container.EncryptionTransform") + versions + le(0, 0, 0, 4),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
    }

    // ------------------------------------------------------------------ Hilfen

    private fun packageSize(pkg: ByteArray): Int {
        val size = ByteBuffer.wrap(pkg).order(ByteOrder.LITTLE_ENDIAN).getLong(0)
        if (size < 0 || size > pkg.size) throw IOException("Datei beschädigt")
        return size.toInt()
    }

    private fun spinHash(algorithm: String, salt: ByteArray, password: String, spin: Int): ByteArray {
        val md = MessageDigest.getInstance(algorithm)
        md.update(salt)
        var h = md.digest(password.toByteArray(Charsets.UTF_16LE))
        val n = ByteArray(4)
        for (i in 0 until spin) {
            n[0] = i.toByte()
            n[1] = (i ushr 8).toByte()
            n[2] = (i ushr 16).toByte()
            n[3] = (i ushr 24).toByte()
            md.update(n)
            h = md.digest(h)
        }
        return h
    }

    private fun digest(algorithm: String, vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance(algorithm)
        parts.forEach { md.update(it) }
        return md.digest()
    }

    /** Auf [n] Bytes kürzen oder mit 0x36 auffüllen. */
    private fun fit(b: ByteArray, n: Int): ByteArray = ByteArray(n) { if (it < b.size) b[it] else 0x36 }

    private fun aes(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }.doFinal(data)

    private fun le32(i: Int) = byteArrayOf(i.toByte(), (i ushr 8).toByte(), (i ushr 16).toByte(), (i ushr 24).toByte())

    private fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
