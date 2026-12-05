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

private val SquareShape = RoundedCornerShape(0.dp)
private val ExpressiveShapes = Shapes()
private val EinkShapes = Shapes(
    extraSmall = SquareShape,
    small = SquareShape,
    medium = SquareShape,
    large = SquareShape,
    extraLarge = SquareShape,
    largeIncreased = SquareShape,
    extraLargeIncreased = SquareShape,
    extraExtraLarge = SquareShape,
)

enum class LibroraBadgeShape {
    Cookie,
    SoftBurst,
    Clover,
    Sunny,
    Arch,
    Gem,
}

object LibroraShapes {
    // Preserve the full Material 3 1.5.0 shape token ladder in expressive mode so
    // SegmentedListItem, morphing Buttons, and ToggleButtons keep spec geometry.
    fun forMode(eink: Boolean): Shapes = if (eink) EinkShapes else ExpressiveShapes

    fun heroCard(eink: Boolean): CornerBasedShape =
        if (eink) SquareShape else RoundedCornerShape(28.dp)

    fun pill(eink: Boolean): CornerBasedShape =
        if (eink) SquareShape else RoundedCornerShape(50)

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    fun badge(badgeShape: LibroraBadgeShape, eink: Boolean): Shape {
        if (eink) return SquareShape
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
