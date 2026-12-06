package com.wechatai.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * P1-3 守护测试：备份排除规则不得被删除或放宽。
 *
 * 设置含模型、搜索与桥接凭证。设置、数据库及其旁路文件须从云备份和设备迁移中排除。
 *
 * 纯 JVM 读源文件（单元测试工作目录为 app 模块目录），不需要 Robolectric：
 * 校验 manifest 声明了两套规则属性，且两个规则文件都排除了 settings prefs 与数据库。
 */
class BackupRulesTest {

    private fun moduleFile(rel: String): File {
        val candidates = listOf(
            File(rel),                              // 工作目录 = app/（Gradle 单测默认）
            File("app/$rel"),                       // 工作目录 = 仓库根
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到 " + rel + "（已尝试 " + candidates.joinToString { it.absolutePath } + "）")
    }

    private fun manifest(): String = moduleFile("src/main/AndroidManifest.xml").readText()
    private fun extractionRules(): String = moduleFile("src/main/res/xml/data_extraction_rules.xml").readText()
    private fun fullBackupRules(): String = moduleFile("src/main/res/xml/backup_rules.xml").readText()

    @Test
    fun manifestDeclaresBothBackupRuleSets() {
        val m = manifest()
        assertTrue("Android 12+ 必须声明 dataExtractionRules", m.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
        assertTrue("Android 11 及以下必须声明 fullBackupContent", m.contains("android:fullBackupContent=\"@xml/backup_rules\""))
        // 云备份与设备迁移通过 manifest 关联的两套规则排除应用数据。
        assertTrue("allowBackup 应保持 true（由排除规则保证密钥不外带）", m.contains("android:allowBackup=\"true\""))
    }

    @Test
    fun settingsAndDatabaseAreExcludedFromLegacyBackup() {
        assertSensitivePathsExcluded("full-backup-content", parseRules(fullBackupRules()))
    }

    @Test
    fun dataExtractionRulesCoverCloudBackupAndDeviceTransfer() {
        val root = parseRules(extractionRules())
        for (section in listOf("cloud-backup", "device-transfer")) {
            val elements = root.getElementsByTagName(section)
            assertTrue("必须包含且只包含一段 $section", elements.length == 1)
            assertSensitivePathsExcluded(section, elements.item(0) as Element)
        }
    }

    private fun parseRules(xml: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(xml.byteInputStream()).documentElement

    private fun assertSensitivePathsExcluded(section: String, root: Element) {
        val expected = setOf(
            "sharedpref" to "wechatai_settings.xml",
            "sharedpref" to "wechatai_settings.xml.bak",
            "database" to "wechatai.db",
            "database" to "wechatai.db-wal",
            "database" to "wechatai.db-shm",
            "database" to "wechatai.db-journal",
        )
        val excludes = root.getElementsByTagName("exclude")
        val actual = (0 until excludes.length).map { index ->
            val rule = excludes.item(index) as Element
            rule.getAttribute("domain") to rule.getAttribute("path")
        }.toSet()
        val missing = expected - actual
        assertTrue("$section 缺少排除规则 $missing", missing.isEmpty())
    }

    @Test
    fun rulesAreExcludesNotIncludes() {
        // 若改成 <include> 白名单，任何新增的 prefs/db 文件都会默认被备份 → 退回不安全状态
        for (xml in listOf(extractionRules(), fullBackupRules())) {
            assertFalse("不得使用 include 白名单", xml.contains("<include"))
            assertTrue("必须使用 exclude", xml.contains("<exclude"))
        }
    }

    @Test
    fun allDomainsAreValidAospValues() {
        // AOSP FullBackup 只认这些 domain；写错（例如把 cache 写成 file/cache）会静默失效
        val allowed = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )
        for (xml in listOf(extractionRules(), fullBackupRules())) {
            for (m in Regex("<(?:exclude|include)\\s+domain=\"([a-z_]+)\"").findAll(xml)) {
                val domain = m.groupValues[1]
                assertTrue("domain 必须是 AOSP 允许值，实际为 " + domain, domain in allowed)
            }
        }
    }

    @Test
    fun rulesDeclarationMatchesActualPaths() {
        // 规则里的路径必须与真实目录结构一致（cache/code_cache 在根下，媒体缓存走 file/media 还是 cache）
        val xml = fullBackupRules()
        assertTrue("cache 属于 root 域", xml.contains("domain=\"root\" path=\"cache\""))
        assertTrue("code_cache 属于 root 域", xml.contains("domain=\"root\" path=\"code_cache\""))
        // 媒体缓存实际位置：MediaCache 使用 cacheDir/media（即 root/cache/media），已在 root/cache 覆盖内
        assertTrue(
            "媒体缓存在 cacheDir 下，应被 root/cache 规则覆盖",
            moduleFile("src/main/res/xml/backup_rules.xml").readText().contains("path=\"cache\""),
        )
    }

    @Test
    fun noPlaintextSecretIsHardcodedInRulesOrManifest() {
        // 规则文件与 manifest 里不得出现任何形似密钥的字面量
        for (text in listOf(manifest(), extractionRules(), fullBackupRules())) {
            assertFalse("不得出现 sk- 字面量", Regex("sk-[A-Za-z0-9-]{8,}").containsMatchIn(text))
            assertFalse("不得出现 32 位 hex token 字面量", Regex("\\b[0-9a-f]{32}\\b").containsMatchIn(text))
        }
    }
}
