package com.goldrift.librora.core.design

import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode

object LibroraIndication {
    object NoRipple : IndicationNodeFactory {
        override fun create(interactionSource: InteractionSource): DelegatableNode = NoRippleNode()

        override fun equals(other: Any?): Boolean = other === this

        override fun hashCode(): Int = System.identityHashCode(this)
    }

    fun forMode(eink: Boolean): Indication? = if (eink) NoRipple else null
}

private class NoRippleNode : Modifier.Node()
