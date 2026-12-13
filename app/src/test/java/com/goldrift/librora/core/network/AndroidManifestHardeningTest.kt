package com.goldrift.librora.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

class AndroidManifestHardeningTest {

    private data class Component(val name: String, val exported: String?)

    private data class ParsedManifest(
        val allowBackup: String?,
        val usesCleartextTraffic: String?,
        val hasNetworkSecurityConfig: Boolean,
        val components: List<Component>,
    ) {
        val exportedComponents: List<String> = components.filter { it.exported == "true" }.map { it.name }
        fun exportedOf(name: String): String? = components.firstOrNull { it.name == name }?.exported
        fun hasComponent(name: String): Boolean = components.any { it.name == name }
    }

    // Namespace-aware parse; android: attributes matched by local name so prefix spelling cannot hide them.
    private fun parseManifest(xml: String): ParsedManifest {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val applications = document.getElementsByTagNameNS("*", "application")
        assertEquals("exactly one <application> element", 1, applications.length)
        val application = applications.item(0) as Element

        fun attribute(element: Element, localName: String): String? {
            val attributes = element.attributes
            for (i in 0 until attributes.length) {
                val attr = attributes.item(i)
                val name = attr.localName ?: attr.nodeName.substringAfter(":", attr.nodeName)
                if (name == localName) return attr.nodeValue
            }
            return null
        }

        val componentTags = listOf("activity", "activity-alias", "receiver", "service", "provider")
        val components = mutableListOf<Component>()
        componentTags.forEach { tag ->
            val nodes = application.getElementsByTagNameNS("*", tag)
            for (i in 0 until nodes.length) {
                val element = nodes.item(i) as Element
                val name = attribute(element, "name")
                if (name != null) components += Component(name, attribute(element, "exported"))
            }
        }
        return ParsedManifest(
            allowBackup = attribute(application, "allowBackup"),
            usesCleartextTraffic = attribute(application, "usesCleartextTraffic"),
            hasNetworkSecurityConfig = attribute(application, "networkSecurityConfig") != null,
            components = components,
        )
    }

    // The single validator shared by the real-file test and every mutation test.
    private fun violations(parsed: ParsedManifest): List<String> {
        val violations = mutableListOf<String>()
        if (parsed.allowBackup != "false") {
            violations += "allowBackup must be false but was " + (parsed.allowBackup ?: "<absent>")
        }
        if (parsed.usesCleartextTraffic != "false") {
            violations += "usesCleartextTraffic must be false but was " + (parsed.usesCleartextTraffic ?: "<absent>")
        }
        if (parsed.hasNetworkSecurityConfig) {
            violations += "networkSecurityConfig attribute must be absent"
        }
        if (parsed.exportedComponents != listOf(".MainActivity")) {
            violations += "exported components must be exactly [.MainActivity] but were " + parsed.exportedComponents
        }
        for (name in listOf(".core.updater.UpdaterInstallReceiver", ".data.download.DownloadService")) {
            if (!parsed.hasComponent(name)) {
                violations += "missing component " + name
            } else if (parsed.exportedOf(name) != "false") {
                violations += name + " must be exported=false but was " + (parsed.exportedOf(name) ?: "<absent>")
            }
        }
        return violations
    }

    private fun manifestFile(): File {
        val candidates = listOf(
            File("app/src/main/AndroidManifest.xml"),
            File("src/main/AndroidManifest.xml"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("AndroidManifest.xml not found; tried " + candidates.map { it.absolutePath })
    }

    @Test
    fun realManifestPinsHardeningAttributesAndExportedComponents() {
        val manifest = manifestFile()
        val parsed = parseManifest(manifest.readText())

        assertEquals("false", parsed.allowBackup)
        assertEquals("false", parsed.usesCleartextTraffic)
        assertFalse(parsed.hasNetworkSecurityConfig)
        assertEquals(1, parsed.exportedComponents.size)
        assertEquals(listOf(".MainActivity"), parsed.exportedComponents)
        assertTrue(parsed.hasComponent(".core.updater.UpdaterInstallReceiver"))
        assertEquals("false", parsed.exportedOf(".core.updater.UpdaterInstallReceiver"))
        assertTrue(parsed.hasComponent(".data.download.DownloadService"))
        assertEquals("false", parsed.exportedOf(".data.download.DownloadService"))
        assertEquals(emptyList<String>(), violations(parsed))

        val mainDir = manifest.parentFile
        assertFalse(
            "network_security_config.xml must not exist",
            File(mainDir, "res/xml/network_security_config.xml").exists(),
        )
    }

    private fun templateManifest(
        allowBackup: String = "false",
        usesCleartextTraffic: String = "false",
        receiverExported: String = "false",
    ): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <manifest xmlns:android="http://schemas.android.com/apk/res/android">
            <application
                android:allowBackup="$allowBackup"
                android:usesCleartextTraffic="$usesCleartextTraffic">
                <activity android:name=".MainActivity" android:exported="true" />
                <receiver android:name=".core.updater.UpdaterInstallReceiver" android:exported="$receiverExported" />
                <service android:name=".data.download.DownloadService" android:exported="false" />
            </application>
        </manifest>
    """.trimIndent()

    @Test
    fun unmutatedTemplatePassesValidator() {
        assertEquals(emptyList<String>(), violations(parseManifest(templateManifest())))
    }

    @Test
    fun allowBackupTrueFailsValidator() {
        val violations = violations(parseManifest(templateManifest(allowBackup = "true")))
        assertTrue(violations.any { it.contains("allowBackup") })
    }

    @Test
    fun usesCleartextTrafficTrueFailsValidator() {
        val violations = violations(parseManifest(templateManifest(usesCleartextTraffic = "true")))
        assertTrue(violations.any { it.contains("usesCleartextTraffic") })
    }

    @Test
    fun secondExportedComponentFailsValidator() {
        val violations = violations(parseManifest(templateManifest(receiverExported = "true")))
        assertTrue(violations.any { it.contains("exported") })
    }
}
