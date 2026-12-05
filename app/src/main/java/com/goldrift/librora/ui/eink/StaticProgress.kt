package com.goldrift.librora.ui.eink

import kotlin.math.roundToInt

fun einkProgressPercent(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * 100).roundToInt()
