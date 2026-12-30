package dev.accontrol.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** 44dp square-ish icon button from the design (back, refresh). */
@Composable
fun SquareIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    iconModifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .size(44.dp)
            .clip(shape)
            .background(if (filled) Pal.Cool else Pal.Card)
            .then(if (filled) Modifier else Modifier.border(1.dp, Pal.BorderStrong, shape))
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, iconModifier.size(20.dp), tint = if (filled) Pal.OnCool else Pal.Soft)
    }
}

/** Round power button: filled in the mode colour when on, grey when off. */
@Composable
fun PowerButton(
    on: Boolean,
    style: ModeStyle,
    size: Dp,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(if (on) style.color else Pal.OffButton, label = "pbg")
    val fg by animateColorAsState(if (on) style.on else Pal.Muted, label = "pfg")
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(AcIcons.Power, null, Modifier.size(size * 0.46f), tint = fg)
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Pal.Muted,
        letterSpacing = 0.7.sp,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
fun darkFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Pal.Card,
    unfocusedContainerColor = Pal.Card,
    disabledContainerColor = Pal.Card,
    focusedTextColor = Pal.Text,
    unfocusedTextColor = Pal.Text,
    cursorColor = Pal.Cool,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent,
    focusedPlaceholderColor = Pal.Muted,
    unfocusedPlaceholderColor = Pal.Muted,
)

/** Rounded field with a hairline border, as in the design. */
fun Modifier.fieldFrame(focused: Boolean = false) =
    this.clip(RoundedCornerShape(14.dp))
        .border(1.dp, if (focused) Pal.Cool else Pal.BorderStrong, RoundedCornerShape(14.dp))

@Composable
fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Pal.Card)
                .border(1.dp, Pal.Border, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Rename AC", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
            TextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                colors = darkFieldColors(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSave(value.text) }),
                modifier = Modifier.fillMaxWidth().fieldFrame(true).focusRequester(focus),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel", color = Pal.Muted) }
                Spacer(Modifier.size(4.dp))
                TextButton(onClick = { onSave(value.text) }, enabled = value.text.isNotBlank()) {
                    Text("Save", color = Pal.Cool, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun RemoveDialog(name: String, onDismiss: () -> Unit, onRemove: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Pal.Card)
                .border(1.dp, Pal.Border, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Remove $name?", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
            Text(
                "It's removed from this app and your watch. The AC itself isn't changed. " +
                    "To bring it back, tap ⟳ on Home while it's on your Wi‑Fi, or add it again with +.",
                fontSize = 14.sp, color = Pal.Muted, lineHeight = 20.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Cancel", color = Pal.Muted) }
                Spacer(Modifier.size(4.dp))
                TextButton(onClick = onRemove) { Text("Remove", color = Pal.Danger, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (enabled) Pal.Cool else Pal.Segment)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (enabled) Pal.OnCool else Pal.Muted)
    }
}
