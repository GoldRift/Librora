package com.goldrift.librora.core.design

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.unit.IntOffset

data class LibroraNavTransitions(
    val enter: EnterTransition,
    val exit: ExitTransition,
    val popEnter: EnterTransition,
    val popExit: ExitTransition,
)

fun libroraNavTransitions(
    eink: Boolean,
    motionScheme: MotionScheme = LibroraMotion.forMode(eink),
): LibroraNavTransitions {
    if (eink) {
        return LibroraNavTransitions(
            enter = EnterTransition.None,
            exit = ExitTransition.None,
            popEnter = EnterTransition.None,
            popExit = ExitTransition.None,
        )
    }

    val spatial: FiniteAnimationSpec<IntOffset> = motionScheme.defaultSpatialSpec()
    val effects: FiniteAnimationSpec<Float> = motionScheme.fastEffectsSpec()
    val enter = fadeIn(effects) + slideInHorizontally(animationSpec = spatial) { it / 10 }
    val exit = fadeOut(effects) + slideOutHorizontally(animationSpec = spatial) { -it / 10 }
    val popEnter = fadeIn(effects) + slideInHorizontally(animationSpec = spatial) { -it / 10 }
    val popExit = fadeOut(effects) + slideOutHorizontally(animationSpec = spatial) { it / 10 }

    return LibroraNavTransitions(
        enter = enter,
        exit = exit,
        popEnter = popEnter,
        popExit = popExit,
    )
}
