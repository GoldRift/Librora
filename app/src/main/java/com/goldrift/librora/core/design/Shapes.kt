package com.goldrift.librora.core.design

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.Shapes
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

private val DefaultShapes = Shapes()

enum class LibroraBadgeShape {
    Cookie,
    SoftBurst,
    Clover,
    Sunny,
    Arch,
    Gem,
}

object LibroraShapes {
    // Share the default Material 3 shape token ladder across regular and e-ink modes.
    fun forMode(eink: Boolean): Shapes = DefaultShapes

    fun heroCard(eink: Boolean): CornerBasedShape = RoundedCornerShape(28.dp)

    fun pill(eink: Boolean): CornerBasedShape = RoundedCornerShape(50)

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    fun badge(badgeShape: LibroraBadgeShape, eink: Boolean): Shape {
        if (eink) return DefaultShapes.medium
        return when (badgeShape) {
            LibroraBadgeShape.Cookie -> MaterialShapes.Cookie9Sided.toShape()
            LibroraBadgeShape.SoftBurst -> MaterialShapes.SoftBurst.toShape()
            LibroraBadgeShape.Clover -> MaterialShapes.Clover4Leaf.toShape()
            LibroraBadgeShape.Sunny -> MaterialShapes.Sunny.toShape()
            LibroraBadgeShape.Arch -> MaterialShapes.Arch.toShape()
            LibroraBadgeShape.Gem -> MaterialShapes.Gem.toShape()
        }
    }
}
