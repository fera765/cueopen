package dev.fluwy.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Estilo central dos campos editáveis: borda sempre visível (contraste maior que as linhas divisórias), fundo
 * levemente diferente e placeholder em cor distinta do valor. O tema usa [border] como `outline`, então todo
 * OutlinedTextField sem cores próprias já herda a borda; campos BasicTextField usam [Modifier.fluwyFieldFrame].
 */
object FieldStyle {
    fun border(c: FluwyColors): Color = if (c.dark) Color(0xFF5E5B56) else Color(0xFFB5AFA4)
    fun container(c: FluwyColors): Color = if (c.dark) Color(0xFF1F1E1D) else Color(0xFFFFFFFF)
    fun placeholder(c: FluwyColors): Color = c.ink3

    @Composable
    fun colors(): TextFieldColors {
        val c = Fluwy.c
        return OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = border(c),
            focusedContainerColor = container(c), unfocusedContainerColor = container(c),
            focusedPlaceholderColor = placeholder(c), unfocusedPlaceholderColor = placeholder(c),
            focusedLabelColor = c.accent, unfocusedLabelColor = c.ink2, focusedTextColor = c.ink, unfocusedTextColor = c.ink)
    }
}

/** Moldura de campo para BasicTextField: borda visível (acento quando focado) e fundo de campo. */
@Composable
fun Modifier.fluwyFieldFrame(focused: Boolean = false, radius: Dp = 14.dp): Modifier {
    val c = Fluwy.c
    val shape = RoundedCornerShape(radius)
    return this.clip(shape).background(FieldStyle.container(c)).border(if (focused) 2.dp else 1.dp, if (focused) c.accent else FieldStyle.border(c), shape)
}
