package io.github.ibd_tools.ibdhealth

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.ProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.encryption.PublicKeyProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.encryption.PublicKeyRecipient
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Date

/** Protected PDFs with the Bouncy Castle version set in build.gradle.kts, which is newer than the one PDFBox-Android was built with. */
class EncryptedPdfTest {
    private fun encrypted(policy: ProtectionPolicy): ByteArray = PDDocument().use { doc ->
        doc.addPage(PDPage()); doc.documentInformation.title = "Invented report"
        doc.protect(policy)
        ByteArrayOutputStream().also(doc::save).toByteArray()
    }

    private fun check(doc: PDDocument) = doc.use {
        assertTrue(it.isEncrypted)
        assertEquals(1, it.numberOfPages)
        assertEquals("Invented report", it.documentInformation.title)
    }

    private fun password(user: String, bits: Int, aes: Boolean) =
        encrypted(StandardProtectionPolicy("owner", user, AccessPermission()).apply { encryptionKeyLength = bits; isPreferAES = aes })

    @Test fun passwordProtected() {
        for ((bits, aes) in listOf(40 to false, 128 to false, 128 to true, 256 to true)) {
            val pdf = password("secret", bits, aes)
            check(PDDocument.load(pdf, "secret"))
            assertThrows(InvalidPasswordException::class.java) { PDDocument.load(pdf) }
        }
    }

    /** Many laboratory PDFs only forbid changes: they open without a password. */
    @Test fun onlyOwnerPassword() {
        for ((bits, aes) in listOf(128 to false, 128 to true, 256 to true)) check(PDDocument.load(password("", bits, aes)))
    }

    /** The part of PDFBox that calls Bouncy Castle directly. */
    @Test fun encryptedForACertificate() {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Test"); val now = System.currentTimeMillis()
        val cert = JcaX509CertificateConverter().setProvider(BouncyCastleProvider()).getCertificate(
            JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date(now - 60_000), Date(now + 3_600_000), name, keys.public)
                .build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private)))
        val pdf = encrypted(PublicKeyProtectionPolicy().apply {
            encryptionKeyLength = 128
            addRecipient(PublicKeyRecipient().apply { x509 = cert; permission = AccessPermission() })
        })
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null); setKeyEntry("test", keys.private, "pw".toCharArray(), arrayOf(cert))
        }
        val file = ByteArrayOutputStream().also { store.store(it, "pw".toCharArray()) }.toByteArray()
        check(PDDocument.load(ByteArrayInputStream(pdf), "pw", ByteArrayInputStream(file), "test"))
    }
}
