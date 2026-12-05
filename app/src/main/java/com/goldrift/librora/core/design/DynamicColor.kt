package com.goldrift.librora.core.design

import android.os.Build

fun useDynamicColor(eink: Boolean, dynamicColor: Boolean, sdkInt: Int): Boolean =
    !eink && dynamicColor && sdkInt >= Build.VERSION_CODES.S
