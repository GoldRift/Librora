package com.goldrift.librora.data.sources.mirror

data class SlumMirror(
    val service: MirrorService,
    val url: String,
    val host: String,
    val status: SlumStatus,
    val protection: Protection,
    val httpStatus: Int?,
    val latencyMs: Long?,
)
