package com.goldrift.librora.core.security

interface SecretStorage {
    fun read(): String?

    fun write(payload: String)

    fun clear()
}
