package com.goldrift.librora.core.updater

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterRedirectAllowlistTest {

    @Test
    fun allowsGithubCom() {
        assertTrue(UpdaterRedirectAllowlist.allows("https://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk"))
    }

    @Test
    fun allowsObjectsGithubusercontent() {
        assertTrue(UpdaterRedirectAllowlist.allows("https://objects.githubusercontent.com/github-production-release-asset-2e65be/123"))
    }

    @Test
    fun rejectsLookAlikeHost() {
        assertFalse(UpdaterRedirectAllowlist.allows("https://github.com.evil.example/steal"))
    }

    @Test
    fun rejectsEvilGithubHost() {
        assertFalse(UpdaterRedirectAllowlist.allows("https://evilgithub.com/steal"))
    }

    @Test
    fun rejectsNonHttps() {
        assertFalse(UpdaterRedirectAllowlist.allows("http://github.com/GoldRift/Librora/releases/download/v1.2.3/librora.apk"))
    }

    @Test
    fun rejectsGarbage() {
        assertFalse(UpdaterRedirectAllowlist.allows("not a url"))
    }
}
