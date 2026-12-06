package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.network.UrlValidation
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

class SlumMirrorParser(
    private val validator: SourceUrlValidator = SourceUrlValidator(),
) {
    fun parse(service: MirrorService, html: String): List<SlumMirror> {
        val document = Jsoup.parse(html)
        return document.select("div.card[id]")
            .mapNotNull { card ->
                if (!service.matchesCardId(card.id())) {
                    null
                } else {
                    parseCard(service, card)
                }
            }
    }

    private fun parseCard(service: MirrorService, card: Element): SlumMirror? {
        val anchor = card.selectFirst("a.card-title") ?: return null
        val rawUrl = anchor.attr("href").trim()
        val url = (validator.validate(rawUrl) as? UrlValidation.Valid)?.url ?: return null

        var readings = card.select(".timeline [data-status][data-http-status][data-latency]")
        if (readings.isEmpty()) {
            readings = card.select("[data-status][data-http-status][data-latency]")
        }
        val lastReading = readings.lastOrNull()

        val badgeStatus = card.selectFirst("span.status-badge")
            ?.text()
            ?.trim()
        val status = SlumStatus.fromPage(badgeStatus)
            ?: SlumStatus.fromPage(lastReading?.attr("data-status"))
            ?: SlumStatus.UNKNOWN

        val httpStatus = lastReading?.attr("data-http-status")
            ?.toIntOrNull()
            ?.takeIf { it in HTTP_STATUS_RANGE }
        val latencyMs = lastReading?.attr("data-latency")
            ?.toLongOrNull()
            ?.takeIf { it >= 0L }

        return SlumMirror(
            service = service,
            url = url.toString(),
            host = url.host,
            status = status,
            protection = protection(card, status),
            httpStatus = httpStatus,
            latencyMs = latencyMs,
        )
    }

    private fun protection(card: Element, status: SlumStatus): Protection {
        val marker = card.select("strong")
            .firstOrNull { it.text().trim().equals("Protected Site", ignoreCase = true) }
            ?: return if (status == SlumStatus.PROTECTED) Protection.UNKNOWN else Protection.NONE

        val vendor = marker.nextElementSibling()
            ?.takeIf { it.tagName() == "span" }
            ?.text()
            ?.trim()
            ?: return Protection.UNKNOWN
        return Protection.fromVendor(vendor)
    }

    private companion object {
        val HTTP_STATUS_RANGE = 100..599
    }
}
