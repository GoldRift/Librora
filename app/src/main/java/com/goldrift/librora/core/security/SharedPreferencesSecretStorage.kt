package com.goldrift.librora.core.security

import android.content.Context

class SharedPreferencesSecretStorage(context: Context) : SecretStorage {
    private val preferences =
        context.applicationContext.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)

    override fun read(): String? = preferences.getString(PAYLOAD_KEY, null)

    override fun write(payload: String) {
        check(preferences.edit().putString(PAYLOAD_KEY, payload).commit()) {
            "Could not persist the encrypted TorBox API key"
        }
    }

    override fun clear() {
        check(preferences.edit().remove(PAYLOAD_KEY).commit()) {
            "Could not clear the encrypted TorBox API key"
        }
    }

    private companion object {
        const val PREFERENCES_FILE = "librora_secrets"
        const val PAYLOAD_KEY = "torbox_api_key_payload"
    }
}
