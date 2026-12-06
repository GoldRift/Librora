package com.goldrift.librora.core.security

interface SecretCipher {
    fun encrypt(plaintext: String): ByteArray

    fun decrypt(ciphertext: ByteArray): String
}
