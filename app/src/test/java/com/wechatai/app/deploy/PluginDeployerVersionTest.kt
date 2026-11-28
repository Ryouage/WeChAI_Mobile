package com.wechatai.app.deploy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P3-8（审查文档不一致 #10）：PluginDeployer 的部署 VERSION 文件与导出 zip 文件名必须来自
 * assets 内置插件副本的 info.prop（preBuild 从 plugin/WeChatAI 同步），不再硬编码。
 *
 * 纯 JVM：bundledVersion 的 assets 读取依赖 android Context，单测覆盖可分离的 parseVersion
 * 纯函数 + 「assets 副本与仓库插件目录版本一致」的防漂移契约（读文件方式参考 BackupRulesTest）。
 */
class PluginDeployerVersionTest {

    private fun moduleFile(vararg relCandidates: String): File {
        val files = relCandidates.map { rel ->
            listOf(File(rel), File("app/$rel"))
        }.flatten()
        return files.firstOrNull { it.isFile }
            ?: error("找不到以下任一文件（已尝试 " + files.joinToString { it.absolutePath } + "）: " + relCandidates.joinToString())
    }

    private fun bundledInfoProp(): File =
        moduleFile("src/main/assets/waplugin/WeChatAI/info.prop")

    private fun repoInfoProp(): File =
        moduleFile("../plugin/WeChatAI/info.prop", "plugin/WeChatAI/info.prop")

    @Test
    fun bundledAssetVersionMatchesRepoPluginVersion() {
        val bundled = PluginDeployer.parseVersion(bundledInfoProp().readText())
        val repo = PluginDeployer.parseVersion(repoInfoProp().readText())
        assertTrue("assets 内置 info.prop 必须含 version（preBuild 同步）", bundled != null)
        assertTrue("仓库 plugin/WeChatAI/info.prop 必须含 version", repo != null)
        assertEquals(
            "APK assets 里的插件副本必须与仓库插件目录同版本（否则一键部署/导出的版本号失真）",
            repo, bundled,
        )
        assertTrue(
            "版本号应为 x.y(.z) 形状，实际 " + bundled,
            Regex("^\\d+\\.\\d+(\\.\\d+)?$").matches(bundled ?: ""),
        )
    }

    @Test
    fun parseVersionHandlesEdgeCases() {
        assertEquals("1.3.4", PluginDeployer.parseVersion("version = 1.3.4"))
        assertEquals("2.0", PluginDeployer.parseVersion("version=2.0"))
        assertEquals(
            "多行时取 version 键，忽略其它键",
            "1.3.4",
            PluginDeployer.parseVersion("name = WeChatAI 微信智能体\nauthor = WeChatAI\nversion = 1.3.4\nupdateTime = 20261128"),
        )
        assertNull("version 值为空 → null（调用方回退 unknown）", PluginDeployer.parseVersion("version ="))
        assertNull("无 version 键 → null", PluginDeployer.parseVersion("name = WeChatAI\nupdateTime = 20261128"))
        assertNull("空文本 → null", PluginDeployer.parseVersion(""))
        assertNull("version_x 是别的键，不得误匹配", PluginDeployer.parseVersion("version_x = 9.9.9"))
    }
}
