package com.wechatai.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wechatai.app.ui.theme.WcaiAccent
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiOnAccent
import com.wechatai.app.ui.theme.WcaiOutline
import com.wechatai.app.ui.theme.WcaiSurface
import com.wechatai.app.ui.theme.WcaiSurfaceVariant
import com.wechatai.app.ui.theme.WcaiText

@Composable
fun SectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = WcaiSurface),
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(14.dp))
            }
            content()
        }
    }
}

@Composable
fun KeyValueRow(label: String, value: String, valueColor: Color = WcaiText) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
        Spacer(Modifier.width(12.dp))
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = valueColor,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(WcaiSurfaceVariant, MaterialTheme.shapes.medium)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = WcaiAccent)
        Text(label, style = MaterialTheme.typography.labelSmall, color = WcaiMuted)
    }
}

@Composable
fun AppTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        label = { Text(label) },
        placeholder = { Text(placeholder, color = WcaiMuted) },
        singleLine = singleLine,
        minLines = minLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = WcaiAccent,
            unfocusedBorderColor = WcaiOutline,
            focusedLabelColor = WcaiAccent,
            cursorColor = WcaiAccent,
        ),
    )
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = WcaiOnAccent,
                checkedTrackColor = WcaiAccent,
                uncheckedTrackColor = WcaiSurfaceVariant,
            ),
        )
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = WcaiAccent, contentColor = WcaiOnAccent),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    FilledTonalButton(
        onClick = onClick, modifier = modifier, enabled = enabled,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        colors = ButtonDefaults.filledTonalButtonColors(contentColor = WcaiAccent),
    ) {
        Text(text)
    }
}

/**
 * 选项按钮（2026-11-29 排版修复）：选中态用颜色表达（紫底深字），不再用「● 」文字前缀——
 * 前缀会让文字变长，在 weight 均分的窄按钮里放不下而换行甩字。
 * 标签恒定不变 → 宽度稳定不换行；单行省略（maxLines=1 + ellipsis）兜底超长标签。
 * 选中态用填充样式（非边框加粗），三态对比清晰且视觉高度不变。
 */
@Composable
fun OptionButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val container = if (selected) WcaiAccent else Color.Transparent
    val content = if (selected) WcaiOnAccent else WcaiText
    val border = if (selected) null else BorderStroke(1.dp, WcaiOutline)
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        border = border,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(
            text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
fun SmallChip(text: String, color: Color = WcaiAccent) {
    Text(
        text,
        fontSize = 11.sp,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}

@Composable
fun LoadingRow(text: String = "加载中…") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), color = WcaiAccent, strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
    }
}

@Composable
fun EmptyHint(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
    }
}

/** 保留 Material 的触控区域、步长和无障碍操作，只绘制滑块和两段轨道。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
) {
    val active = if (enabled) WcaiAccent else WcaiMuted
    val inactive = if (enabled) WcaiOutline else WcaiSurfaceVariant
    Slider(
        modifier = modifier.semantics { contentDescription = label },
        value = value,
        valueRange = valueRange,
        onValueChange = onValueChange,
        steps = steps,
        enabled = enabled,
        thumb = { Spacer(Modifier.size(14.dp).background(active, CircleShape)) },
        track = { state ->
            val fraction = (state.value - valueRange.start) / (valueRange.endInclusive - valueRange.start)
            Box(Modifier.fillMaxWidth().height(4.dp).background(inactive, CircleShape)) {
                Spacer(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(active, CircleShape))
            }
        },
    )
}

@Composable
fun LabeledSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
    valueText: String = "",
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
        }
        AppSlider(
            label = label,
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
        )
    }
}
