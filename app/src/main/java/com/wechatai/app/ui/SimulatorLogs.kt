package com.wechatai.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.EmptyHint
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed
import com.wechatai.app.ui.theme.WcaiSurfaceVariant
import com.wechatai.app.ui.theme.WcaiText

@Composable
fun SimulatorScreen(vm: MainViewModel) {
    val messages by vm.simulatorMessages.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Box(Modifier.weight(1f)) {
            if (messages.isEmpty()) {
                Text(
                    "这里可以在没有微信的环境下测试智能体的记忆、人格与工具调用。\n发送几条消息试试，然后到「人格」页触发反思。",
                    modifier = Modifier.padding(24.dp),
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = WcaiMuted,
                )
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(messages) { m -> MessageBubble(m) }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppTextField(
                label = "消息",
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = "以「" + MainViewModel.SIM_NAME + "」的身份说点什么…",
            )
            PrimaryButton("发送", {
                if (input.isNotBlank()) {
                    vm.sendSimulator(input)
                    input = ""
                }
            })
        }
        SecondaryButton("清空模拟对话", { vm.clearSimulator() }, Modifier.padding(horizontal = 16.dp).fillMaxWidth())
    }
}

@Composable
private fun MessageBubble(m: SimMessage) {
    val isUser = m.role == "user"
    val isSystem = m.role == "system"
    val bg = when {
        isSystem -> Color(0xFF1B2433)
        isUser -> WcaiGreen.copy(alpha = 0.18f)
        else -> WcaiSurfaceVariant
    }
    val fg = when {
        isSystem -> WcaiMuted
        else -> WcaiText
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .background(bg, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (!isSystem) {
                Text(if (isUser) MainViewModel.SIM_NAME else "AI", style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = WcaiMuted)
            }
            Text(m.text, color = fg, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            if (m.detail.isNotBlank()) Text(m.detail, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = WcaiMuted)
        }
    }
}

@Composable
fun LogsScreen(vm: MainViewModel) {
    val logs by vm.logs.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("刷新", { vm.refreshLogs() }, Modifier.weight(1f))
        }
        if (logs.isEmpty()) {
            EmptyHint("暂无日志")
        } else {
            LazyColumn(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                items(logs) { line ->
                    val color = when {
                        line.contains("[ERROR]") -> WcaiRed
                        line.contains("[WARN]") -> Color(0xFFFBBF24)
                        else -> WcaiMuted
                    }
                    Text(line, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}