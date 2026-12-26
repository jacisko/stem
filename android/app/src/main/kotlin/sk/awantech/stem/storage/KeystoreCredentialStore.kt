package sk.awantech.stem.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import sk.awantech.stem.core.CredentialStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.StemJson
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The pairing in one file, so that its fields never disagree, encrypted with a
 * key that cannot leave the Android Keystore. The file holds the IV and then the
 * encrypted JSON.
 */
class KeystoreCredentialStore(
    context: Context,
    private val log: EventLog? = null,
    private val alias: String = "stem.credentials",
) : CredentialStore {
    private val dir = context.filesDir
    private val file = File(dir, FILE_NAME)

    override fun load(): Credentials? = AtomicFiles.read(file, ::decrypt, log)

    override fun save(c: Credentials) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // The Keystore picks the IV itself, a new one each time.
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        check(cipher.iv.size == IV_BYTES)
        val json = StemJson.json.encodeToString(Credentials.serializer(), c)
        AtomicFiles.write(file, cipher.iv + cipher.doFinal(json.encodeToByteArray()))
    }

    override fun clear() {
        // Also the copies kept of a file that could not be read.
        dir.listFiles { f -> f.name.startsWith(FILE_NAME) }.orEmpty().forEach { it.delete() }
        keyStore().deleteEntry(alias)
    }

    private fun decrypt(bytes: ByteArray): Credentials {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key()), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        val json = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        return StemJson.json.decodeFromString(Credentials.serializer(), json)
    }

    private fun keyStore() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun key() = keyStore().getKey(alias, null) as SecretKey?

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(spec) }
            .generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FILE_NAME = "credentials.bin"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
