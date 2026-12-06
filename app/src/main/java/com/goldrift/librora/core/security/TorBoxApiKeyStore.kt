package com.goldrift.librora.core.security

import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class TorBoxApiKeyStore(
    private val cipher: SecretCipher,
    private val storage: SecretStorage,
) {
    private val hasKeyState = MutableStateFlow(storage.read() != null)
    val hasKey: StateFlow<Boolean> = hasKeyState.asStateFlow()

    @Synchronized
    fun save(key: String) {
        storage.write(Base64.getEncoder().encodeToString(cipher.encrypt(key)))
        hasKeyState.value = true
    }

    @Synchronized
    fun read(): String? {
        val payload = storage.read()
        if (payload == null) {
            hasKeyState.value = false
            return null
        }
        return try {
            val key = cipher.decrypt(Base64.getDecoder().decode(payload))
            hasKeyState.value = true
            key
        } catch (failure: Exception) {
            // A corrupt payload or invalidated Keystore key cannot be recovered; drop it so the user can re-enter the key.
            storage.clear()
            hasKeyState.value = false
            null
        }
    }

    @Synchronized
    fun clear() {
        storage.clear()
        hasKeyState.value = false
    }
}
