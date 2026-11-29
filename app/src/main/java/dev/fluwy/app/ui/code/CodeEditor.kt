package dev.fluwy.app.ui.code

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.fluwy.app.ui.theme.Fluwy

/** Cores do realce, derivadas do tema (claro/escuro). */
data class CodePalette(val keyword: Color, val string: Color, val comment: Color, val number: Color, val key: Color, val heading: Color, val code: Color, val punct: Color)

@Composable
fun codePalette(): CodePalette {
    val c = Fluwy.c
    return if (c.dark) CodePalette(Color(0xFFC792EA), Color(0xFFC3E88D), Color(0xFF7F8C98), Color(0xFFF78C6C), Color(0xFF82AAFF), Color(0xFFFFCB6B), Color(0xFF89DDFF), c.ink3)
    else CodePalette(Color(0xFF8A3FD1), Color(0xFF2E7D32), Color(0xFF8A8F98), Color(0xFFD35400), Color(0xFF1F5FD1), Color(0xFFB26A00), Color(0xFF00838F), c.ink3)
}

/** Aplica os trechos já calculados ([tokens] de [source]) como estilos; o texto não muda, então o mapeamento é identidade. */
class CodeVisualTransformation(private val source: String, private val tokens: List<SyntaxHighlighter.Token>, private val p: CodePalette) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (tokens.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        // Texto mudou e o realce novo ainda não chegou: reaproveita os trechos fora da região editada.
        val use = if (raw == source) tokens else IncrementalHighlight.reuse(source, tokens, raw)
        val b = AnnotatedString.Builder(raw)
        use.forEach { t ->
            val s = t.start.coerceIn(0, raw.length); val e = t.end.coerceIn(s, raw.length)
            if (e > s) b.addStyle(style(t.kind), s, e)
        }
        return TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }

    private fun style(k: SyntaxHighlighter.Kind) = when (k) {
        SyntaxHighlighter.Kind.KEYWORD -> SpanStyle(color = p.keyword, fontWeight = FontWeight.SemiBold)
        SyntaxHighlighter.Kind.STRING -> SpanStyle(color = p.string)
        SyntaxHighlighter.Kind.COMMENT -> SpanStyle(color = p.comment, fontStyle = FontStyle.Italic)
        SyntaxHighlighter.Kind.NUMBER -> SpanStyle(color = p.number)
        SyntaxHighlighter.Kind.KEY -> SpanStyle(color = p.key)
        SyntaxHighlighter.Kind.HEADING -> SpanStyle(color = p.heading, fontWeight = FontWeight.Bold)
        SyntaxHighlighter.Kind.CODE -> SpanStyle(color = p.code)
        SyntaxHighlighter.Kind.PUNCT -> SpanStyle(color = p.punct)
    }

    override fun equals(other: Any?) = other is CodeVisualTransformation && other.source === source && other.tokens === tokens && other.p == p
    override fun hashCode() = System.identityHashCode(tokens) * 31 + p.hashCode()
}

/**
 * Editor de código: números de linha, realce e, por padrão, quebra de linha suave (sem rolagem horizontal).
 * Com a quebra ligada, a linha lógica quebrada mostra o número só na 1ª linha visual ([LineGutter]); o texto em si
 * não muda (a transformação de realce é identidade), então cursor e edição seguem corretos.
 */
@Composable
fun CodeEditor(text: String, onChange: (String) -> Unit, fileName: String, modifier: Modifier = Modifier, softWrap: Boolean = true) {
    val c = Fluwy.c
    val palette = codePalette()
    val lang = remember(fileName) { SyntaxHighlighter.langFor(fileName) }
    // Tokenização em segundo plano com debounce (arquivos grandes); a transformação usa o último resultado.
    var hl by remember(lang) { mutableStateOf("" to emptyList<SyntaxHighlighter.Token>()) }
    LaunchedEffect(text, lang) {
        if (lang == SyntaxHighlighter.Lang.PLAIN || text.length > IncrementalHighlight.MAX_CHARS) { hl = text to emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(IncrementalHighlight.debounceMs(text.length))
        hl = text to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { SyntaxHighlighter.tokenize(text, lang) }
    }
    val transformation = remember(hl, palette) { CodeVisualTransformation(hl.first, hl.second, palette) }
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = c.ink,
        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
            androidx.compose.ui.text.style.LineHeightStyle.Trim.None))
    // Rótulos por linha visual, recalculados a cada layout (largura, fonte ou texto mudam a quebra).
    var gutter by remember { mutableStateOf<List<String>>(emptyList()) }
    val fallback = remember(text) { (1..LineGutter.logicalLineStarts(text).size).map { it.toString() } }
    val labels = if (softWrap) gutter.ifEmpty { fallback } else fallback
    Row(modifier.background(c.surface).verticalScroll(rememberScrollState())) {
        Text(labels.joinToString("\n"), style = style.copy(color = c.ink3, textAlign = TextAlign.End), softWrap = false,
            modifier = Modifier.background(c.surface2).padding(horizontal = 8.dp, vertical = 8.dp).widthIn(min = 28.dp))
        val box = if (softWrap) Modifier.weight(1f) else Modifier.weight(1f).horizontalScroll(rememberScrollState())
        Box(box) {
            BasicTextField(text, onChange, textStyle = style, visualTransformation = transformation, cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                onTextLayout = { layout ->
                    if (softWrap) runCatching {
                        val n = layout.layoutInput.text.length
                        val cur = layout.layoutInput.text.text
                        if (cur == text) gutter = LineGutter.labels(text, layout.lineCount) { off -> layout.getLineForOffset(off.coerceIn(0, n)) }
                    }
                },
                modifier = if (softWrap) Modifier.padding(8.dp).fillMaxWidth() else Modifier.padding(8.dp).widthIn(min = 300.dp))
        }
    }
}
