package com.goldrift.librora.ui.sources

import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.extensions.ExtensionCapability
import com.goldrift.librora.data.extensions.ExtensionManifest
import com.goldrift.librora.data.extensions.ExtensionOrigin
import com.goldrift.librora.data.extensions.ExtensionPagination
import com.goldrift.librora.data.extensions.SemVer
import org.junit.Assert.assertEquals
import org.junit.Test

class SourcesGroupingTest {
    private val repoA = "https://a.example/index.json"
    private val repoB = "https://b.example/index.json"
    private val orphanRepo = "https://orphan.example/index.json"

    private fun row(id: String, origin: ExtensionOrigin) = SourceRow(
        manifest = ExtensionManifest(
            id = SourceId(id),
            name = id,
            version = SemVer(1, 0, 0),
            apiVersion = 1,
            mediaTypes = listOf(MediaType.EBOOK),
            hosts = listOf("example.invalid"),
            capabilities = setOf(ExtensionCapability.SEARCH),
            pagination = ExtensionPagination.PAGE,
            filters = emptySet(),
            settings = emptyList(),
        ),
        origin = origin,
        enabled = true,
        health = "",
        lastError = null,
        remotelyDisabled = false,
        hasPreviousVersion = false,
        settingsValues = emptyMap(),
    )

    private fun ids(group: SourceRepoGroup) = group.sources.map { it.manifest.id.value }

    @Test
    fun groupsFollowRepoOrderThenOrphanSeedAndDev() {
        val sources = listOf(
            row("B1", ExtensionOrigin.Repository(repoB)),
            row("S1", ExtensionOrigin.Seed),
            row("A1", ExtensionOrigin.Repository(repoA)),
            row("B2", ExtensionOrigin.Repository(repoB)),
            row("O1", ExtensionOrigin.Repository(orphanRepo)),
            row("D1", ExtensionOrigin.Dev),
            row("A2", ExtensionOrigin.Repository(repoA)),
        )

        val groups = groupSourcesByRepo(sources, repos = listOf(repoA, repoB))

        assertEquals(
            listOf(
                ExtensionOrigin.Repository(repoA),
                ExtensionOrigin.Repository(repoB),
                ExtensionOrigin.Repository(orphanRepo),
                ExtensionOrigin.Seed,
                ExtensionOrigin.Dev,
            ),
            groups.map { it.origin },
        )
        assertEquals(listOf("A1", "A2"), ids(groups[0]))
        assertEquals(listOf("B1", "B2"), ids(groups[1]))
        assertEquals(listOf("O1"), ids(groups[2]))
        assertEquals(listOf("S1"), ids(groups[3]))
        assertEquals(listOf("D1"), ids(groups[4]))
    }

    @Test
    fun reposWithoutInstalledSourcesProduceNoGroup() {
        val groups = groupSourcesByRepo(
            sources = listOf(row("S1", ExtensionOrigin.Seed)),
            repos = listOf(repoA),
        )

        assertEquals(listOf(ExtensionOrigin.Seed), groups.map { it.origin })
        assertEquals(emptyList<SourceRepoGroup>(), groupSourcesByRepo(emptyList(), listOf(repoA)))
    }
}
