package squareup.mobile

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.Font
import squareup.mobile.resources.Res
import squareup.mobile.resources.tektur_regular
import squareup.mobile.resources.tektur_bold

data class Palette(
    val dark: Boolean, val background: Color, val text: Color, val primary: Color,
    val secondary: Color, val accent: Color, val surface: Color, val shadow: Color,
    val onPrimary: Color, val muted: Color, val input: Color
) {
    val bar get() = if (dark) secondary else primary
}

val LightPalette = Palette(
    dark = false,
    background = Color(0xFFFAEEE7),
    text = Color(0xFF142914),
    primary = Color(0xFF2C5426),
    secondary = Color(0xFF9DC297),
    accent = Color(0xFFF3B198),
    surface = Color(0xFFE6EDD9),
    shadow = Color(0xFF2C5426),
    onPrimary = Color(0xFFFAEEE7),
    muted = Color(0xFF496349),
    input = Color(0xFFD8E8CF)
)
val DarkPalette = Palette(
    dark = true,
    background = Color(0xFF172119),
    text = Color(0xFFFAEEE7),
    primary = Color(0xFF9DC297),
    secondary = Color(0xFF293E2C),
    accent = Color(0xFFF3B198),
    surface = Color(0xFF202D23),
    shadow = Color(0xFF587753),
    onPrimary = Color(0xFF142914),
    muted = Color(0xFFBACDB8),
    input = Color(0xFF344A35)
)
val LocalPalette = staticCompositionLocalOf { LightPalette }
internal val LocalFooterActions = staticCompositionLocalOf { false }
internal val BarText = LightPalette.background
internal val SelectedNavigationBackground = Color(0xFFB7CBB0)
val Corner = RoundedCornerShape(6.dp)
val Gap = 10.dp

@Composable
fun SquareTheme(selection: String, content: @Composable () -> Unit) {
    val dark = selection == "DARK" || (selection == "SYSTEM" && isSystemInDarkTheme())
    val p = if (dark) DarkPalette else LightPalette
    val family = FontFamily(Font(Res.font.tektur_regular, FontWeight.Normal), Font(Res.font.tektur_bold, FontWeight.Bold))
    fun style(size: Int, bold: Boolean = false) = TextStyle(fontFamily = family, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, lineHeight = (size + 5).sp)
    val typography = Typography(
        displayLarge = style(42, true), displayMedium = style(34, true), displaySmall = style(29, true),
        headlineLarge = style(28, true), headlineMedium = style(24, true), headlineSmall = style(21, true),
        titleLarge = style(20, true), titleMedium = style(16, true), titleSmall = style(14, true),
        bodyLarge = style(16), bodyMedium = style(14), bodySmall = style(12),
        labelLarge = style(15, true), labelMedium = style(13, true), labelSmall = style(11, true)
    )
    val colors = if (dark) darkColorScheme(primary = p.primary, onPrimary = p.onPrimary, background = p.background, onBackground = p.text, surface = p.surface, onSurface = p.text, error = p.accent, outline = Color.Transparent, outlineVariant = Color.Transparent)
    else lightColorScheme(primary = p.primary, onPrimary = p.onPrimary, background = p.background, onBackground = p.text, surface = p.surface, onSurface = p.text, error = Color(0xFF8A3929), outline = Color.Transparent, outlineVariant = Color.Transparent)
    CompositionLocalProvider(LocalPalette provides p, LocalContentColor provides p.text) {
        MaterialTheme(colorScheme = colors, typography = typography, shapes = Shapes(extraSmall = Corner, small = Corner, medium = Corner, large = Corner, extraLarge = Corner), content = content)
    }
}

@Composable
fun Block(
    modifier: Modifier = Modifier,
    color: Color = LocalPalette.current.surface,
    shadow: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val raised = shadow || onClick != null
    Raised(modifier, enabled = raised) {
        Column(
            Modifier.fillMaxWidth().clip(Corner).background(color)
                .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
                .padding(horizontal = 17.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp), content = content
        )
    }
}

@Composable
private fun Raised(modifier: Modifier = Modifier, enabled: Boolean, content: @Composable BoxScope.() -> Unit) {
    val p = LocalPalette.current
    Box(modifier.padding(end = 2.dp, bottom = 3.dp), propagateMinConstraints = true) {
        val shadow = if (LocalFooterActions.current && !p.dark) p.text else p.shadow
        if (enabled) Box(Modifier.matchParentSize().offset(2.dp, 3.dp).background(shadow, Corner))
        content()
    }
}

@Composable
fun Action(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, primary: Boolean = true, icon: Glyph? = null, accent: Boolean = false) {
    val p = LocalPalette.current
    val background = when {
        !enabled -> if (p.dark) p.surface else Color(0xFFDEDFD8)
        accent -> p.accent
        primary -> p.primary
        LocalFooterActions.current && !p.dark -> p.secondary
        else -> p.input
    }
    Raised(modifier, enabled) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Corner)
                .background(background)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 17.dp, vertical = 13.dp),
            horizontalArrangement = if (icon == null) Arrangement.Center else Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val foreground = when {
                !enabled && !p.dark -> Color(0xFF626761)
                enabled && accent -> LightPalette.text
                enabled && primary -> p.onPrimary
                else -> p.text
            }
            Text(label, modifier = if (icon == null) Modifier else Modifier.weight(1f), color = foreground,
                style = MaterialTheme.typography.labelLarge, textAlign = if (icon == null) TextAlign.Center else TextAlign.Start)
            if (icon != null) {
                Spacer(Modifier.width(9.dp))
                AppIcon(icon, foreground)
            }
        }
    }
}

@Composable
fun Field(label: String, value: String, change: (String) -> Unit, placeholder: String = "", error: String? = null, password: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, enabled: Boolean = true, singleLine: Boolean = true, large: Boolean = false, hint: String? = null) {
    val p = LocalPalette.current
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Raised(enabled = enabled) {
            TextField(
                value, change, Modifier.fillMaxWidth().testTag("field:$label").semantics { contentDescription = label },
                enabled = enabled, singleLine = singleLine, maxLines = if (singleLine) 1 else 3,
                shape = Corner, textStyle = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.bodyLarge,
                placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = p.muted) },
                label = if (hint != null) {
                    { Text(hint, style = MaterialTheme.typography.bodySmall, color = p.muted) }
                } else null,
                isError = error != null,
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else keyboard,
                    imeAction = if (singleLine) ImeAction.Done else ImeAction.Default
                ),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent,
                    focusedContainerColor = p.secondary, unfocusedContainerColor = p.input,
                    disabledContainerColor = p.surface, errorContainerColor = p.input,
                    focusedTextColor = p.text, unfocusedTextColor = p.text, cursorColor = p.primary
                )
            )
        }
        if (error != null) {
            val color = if (LocalContentColor.current == BarText) p.accent else MaterialTheme.colorScheme.error
            Text(error, style = MaterialTheme.typography.bodySmall, color = color)
        }
    }
}

@Composable
fun <T> Choice(label: String, value: T?, choices: List<T>, name: (T) -> String, onChange: (T) -> Unit, enabled: Boolean = true, error: String? = null) {
    val p = LocalPalette.current
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        val selectable = enabled && choices.isNotEmpty()
        Raised(enabled = selectable) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(Corner).background(if (selectable) p.input else p.surface)
                    .clickable(enabled = selectable, role = Role.DropdownList) { expanded = true }
                    .padding(horizontal = 17.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(value?.let(name) ?: "Выберите", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.width(12.dp))
                AppIcon(Glyph.DOWN, p.text)
            }
            DropdownMenu(expanded, { expanded = false }, shape = Corner, containerColor = p.surface) {
                choices.forEach { choice ->
                    DropdownMenuItem(text = { Text(name(choice), style = MaterialTheme.typography.bodyLarge) }, onClick = { onChange(choice); expanded = false })
                }
            }
        }
        if (error != null) FormError(error)
    }
}

@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val p = LocalPalette.current
    Raised(enabled = enabled) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(Corner)
                .background(if (checked) p.secondary else p.input)
                .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
                .padding(horizontal = 17.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.width(9.dp))
            if (checked) AppIcon(Glyph.CHECK, p.text, 18)
            else Box(Modifier.size(17.dp).background(p.surface, Corner))
        }
    }
}

@Composable
fun Section(label: String) = Text(label, style = MaterialTheme.typography.titleLarge)

@Composable
fun Muted(label: String) = Text(label, color = LocalPalette.current.muted, style = MaterialTheme.typography.bodyMedium)

@Composable
internal fun MoneyText(value: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleMedium) {
    Text(value.replace(' ', '\u00a0'), modifier, softWrap = false, textAlign = TextAlign.End, style = style)
}

@Composable
internal fun ValueRow(
    label: String,
    amount: String,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    amountStyle: TextStyle = style
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), style = style)
        MoneyText(amount, style = amountStyle)
    }
}
