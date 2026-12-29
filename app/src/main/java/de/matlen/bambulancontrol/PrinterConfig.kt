package de.matlen.bambulancontrol

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class PrinterConfig(val ip: String, val serial: String, val code: String) {
    fun validationError(): String? {
        val parts = ip.split('.')
        val bytes = parts.map { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { !it.matches(Regex("[0-9]{1,3}")) || (it.length > 1 && it.startsWith("0")) } ||
            bytes.any { it == null || it !in 0..255 }) return "Bitte eine gültige IPv4-Adresse eingeben."
        val a = bytes[0]!!
        val b = bytes[1]!!
        if (!(a == 10 || a == 172 && b in 16..31 || a == 192 && b == 168 || a == 169 && b == 254))
            return "Nur private IPv4-Adressen im lokalen Netz werden unterstützt."
        if (!serial.matches(Regex("[A-Za-z0-9]{8,32}"))) return "Bitte die Seriennummer überprüfen."
        if (!code.matches(Regex("[!-~]{8}"))) return "Der LAN Access Code muss aus 8 ASCII-Zeichen bestehen."
        return null
    }
}

class ConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("printer_secure", Context.MODE_PRIVATE)
    private val alias = "bambulancontrol-config"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    fun load(): PrinterConfig? {
        val encoded = prefs.getString("config", null) ?: return null
        val raw = Base64.decode(encoded, Base64.NO_WRAP)
        require(raw.size > 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        val json = JSONObject(String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8))
        return PrinterConfig(json.getString("ip"), json.getString("serial"), json.getString("code"))
            .also { require(it.validationError() == null) }
    }

    fun save(config: PrinterConfig) {
        require(config.validationError() == null)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val json = JSONObject().put("ip", config.ip).put("serial", config.serial).put("code", config.code)
        val encrypted = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("config", Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)).commit())
    }

    fun clear() { check(prefs.edit().clear().commit()) }
}
