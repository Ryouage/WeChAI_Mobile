package com.wechatai.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.deploy.PluginDeployer
import com.wechatai.app.ui.components.KeyValueRow
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed

@Composable
fun PluginScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.engineState.collectAsStateWithLifecycle()
    val deploy by vm.deployResult.collectAsStateWithLifecycle()
    var wechatVer by remember { mutableStateOf(pkgVersion(context, "com.tencent.mm")) }
    var wauxvVer by remember { mutableStateOf(pkgVersion(context, "io.github.wauxv.v1")) }
    var installed by remember { mutableStateOf(PluginDeployer.installedVersion(context)) }
    var hasStorage by remember { mutableStateOf(!PluginDeployer.needsStoragePermission(context)) }
    LaunchedEffect(Unit) {
        wechatVer = pkgVersion(context, "com.tencent.mm")
        wauxvVer = pkgVersion(context, "io.github.wauxv.v1")
        installed = PluginDeployer.installedVersion(context)
        hasStorage = !PluginDeployer.needsStoragePermission(context)
    }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("环境检测") {
                KeyValueRow("微信", wechatVer ?: "未安装", if (wechatVer != null) WcaiGreen else WcaiRed)
                KeyValueRow("WAuxiliary", wauxvVer ?: "未安装", if (wauxvVer != null) WcaiGreen else WcaiRed)
                KeyValueRow("已部署插件", installed ?: "未部署", if (installed != null) WcaiGreen else WcaiAmber)
                KeyValueRow("文件访问权限", if (hasStorage) "已授权" else "未授权", if (hasStorage) WcaiGreen else WcaiRed)
                KeyValueRow("插件目录", PluginDeployer.waPluginDir(context)?.absolutePath ?: "未找到（请先打开一次微信）")
            }
        }
        item {
            SectionCard("一键部署") {
                Text(
                    "App 内置了 WAuxiliary 插件包。授予「所有文件访问权限」后可直接写入微信的插件目录：\n" +
                        "/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
                Spacer(Modifier.height(10.dp))
                if (!hasStorage) {
                    PrimaryButton("去授权文件访问", {
                        PluginDeployer.openAllFilesAccessSettings(context)
                    }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("部署插件", { vm.deployPlugin(); installed = PluginDeployer.installedVersion(context) }, Modifier.weight(1f))
                    SecondaryButton("导出插件包", { vm.exportPlugin() }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("复制桥接配置", {
                    val text = "http://127.0.0.1:" + settings.bridge.port + "\n令牌: " + settings.bridge.token
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("wechatai_bridge", text))
                    vm.showToast("桥接配置已复制")
                }, Modifier.fillMaxWidth())
                if (deploy != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(deploy!!.message, style = MaterialTheme.typography.bodySmall, color = if (deploy!!.ok) WcaiGreen else WcaiRed)
                }
            }
        }
        item {
            SectionCard("使用步骤") {
                val steps = listOf(
                    "1. 手机已 root，并在 LSPosed 中启用 WAuxiliary（作用域勾选微信）。",
                    "2. 本页点击「部署插件」，把 WeChatAI 插件写入微信插件目录。",
                    "3. 打开微信 → 设置 → WAuxiliary → 插件管理，启用 WeChatAI 插件。",
                    "4. 在插件设置中填入本页的桥接地址与令牌（默认 127.0.0.1:" + settings.bridge.port + "）。",
                    "5. 保持本 App 的后台服务运行，即可按触发规则自动回复。",
                    "6. 若系统限制后台，请在电池设置中允许本 App 与微信后台运行。",
                )
                steps.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp)) }
            }
        }
        item {
            SectionCard("说明") {
                Text(
                    "WAuxiliary 通过 LSPosed 注入微信进程；没有 root / LSPosed 时插件无法生效。\n" +
                        "本 App 在没有插件时也可以使用「模拟聊天」完整测试记忆与人格逻辑。",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
                Spacer(Modifier.height(6.dp))
                KeyValueRow("插件状态", if (System.currentTimeMillis() - state.pluginLastSeenAt < 15 * 60_000L) "在线" else "未连接")
                KeyValueRow("登录微信", state.pluginLoginWxid.ifBlank { "-" })
                KeyValueRow("微信版本", state.pluginHostVer.ifBlank { "-" })
            }
        }
    }
}

private fun pkgVersion(context: Context, pkg: String): String? = try {
    val info = context.packageManager.getPackageInfo(pkg, 0)
    info.versionName
} catch (e: PackageManager.NameNotFoundException) {
    null
}