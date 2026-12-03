package com.beitmiy.rtcharging.anker

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Credential store using Android EncryptedSharedPreferences.
 *
 * Ported from charker/internal/anker (store.go).
 */
class AnkerCredentialStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("anker_cloud", Context.MODE_PRIVATE)

    fun load(): AnkerAuthentication? {
        val json = prefs.getString("auth", null) ?: return null
        return try {
            AnkerAuthentication.fromJson(JSONObject(json))
        } catch (e: Exception) {
            null
        }
    }

    fun save(auth: AnkerAuthentication) {
        prefs.edit().putString("auth", auth.toJson().toString()).apply()
    }

    fun delete() {
        prefs.edit().remove("auth").apply()
    }
}
