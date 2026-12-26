package ro.radioiot.control

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Short secrets, encrypted with a key that never leaves the Android Keystore. They are not part of any backup or log. */
class SafeStore(c: Context, name: String, private val alias: String) {
    private val pref = c.getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    /** [id] is authenticated together with the text, so a value cannot be moved to another entry. */
    fun store(id: String, text: String): Boolean = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); c.updateAAD(id.toByteArray())
        val bytes = c.doFinal(text.toByteArray()); val b = Base64.getEncoder()
        pref.edit().putString(id, b.encodeToString(c.iv) + ":" + b.encodeToString(bytes)).apply(); true
    }.getOrDefault(false)
    fun load(id: String): String? = runCatching {
        val parts = pref.getString(id, null)?.split(":") ?: return null; val b = Base64.getDecoder()
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.decode(parts[0]))); c.updateAAD(id.toByteArray())
        String(c.doFinal(b.decode(parts[1])), Charsets.UTF_8)
    }.getOrNull()
    fun has(id: String) = pref.contains(id)
    fun remove(id: String) { pref.edit().remove(id).apply() }
    fun clear() { pref.edit().clear().apply() }
}

/** The APRS passcode belongs to a callsign without SSID; another callsign never receives it. */
class AprsPasscode(c: Context) {
    private val safe = SafeStore(c, "aprs-secret", "aprs-passcode-v1")
    companion object { fun owner(call: String) = AprsProtocol.normalize(call).substringBefore('-'); fun valid(s: String) = s.matches(Regex("[0-9]{1,6}"))
        /** The APRS-IS code is a public checksum of the callsign, not a secret; the network leaves it to the licensed owner of the callsign. */
        fun of(call: String): String? { val c = owner(call); if (!c.matches(Regex("(?=.*[0-9])(?=.*[A-Z])[A-Z0-9]{3,9}"))) return null
            var h = 0x73e2; c.forEachIndexed { i, x -> h = h xor (x.code shl (if (i % 2 == 0) 8 else 0)) }; return (h and 0x7fff).toString() }
    }
    fun load(call: String) = owner(call).ifBlank { null }?.let(safe::load)
    fun kept(call: String) = safe.has(owner(call))
    fun keep(call: String, code: String) = valid(code) && owner(call).isNotBlank() && safe.store(owner(call), code)
    fun forget() = safe.clear()
}
