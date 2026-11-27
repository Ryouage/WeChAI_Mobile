package com.wechatai.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P1-3 守护测试：备份排除规则不得被删除或放宽。
 *
 * 背景：`wechatai_settings`（settings_json）内含 4 类密钥——provider.apiKey、vision.provider.apiKey、
 * search.apiKey、bridge.token。一旦把该 prefs 纳入云备份/adb 备份/设备迁移，密钥就会离开设备。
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
        // allowBackup 保持 true 是刻意选择（换机可迁移人格/记忆），安全性由排除规则保证
        assertTrue("allowBackup 应保持 true（由排除规则保证密钥不外带）", m.contains("android:allowBackup=\"true\""))
    }

    @Test
    fun settingsPrefsAreExcludedInBothRuleSets() {
        for ((name, xml) in listOf("data_extraction_rules" to extractionRules(), "backup_rules" to fullBackupRules())) {
            assertTrue(name + " 必须排除 wechatai_settings.xml", xml.contains("path=\"wechatai_settings.xml\""))
            assertTrue(
                name + " 必须用 sharedpref 域（不能写绝对路径）",
                xml.contains("domain=\"sharedpref\""),
            )
            assertTrue(name + " 必须排除数据库", xml.contains("path=\"wechatai.db\""))
            // cache/ 位于应用私有目录根下（root 域），曾经误写成 file 域导致规则实际不生效
            assertTrue(name + " 必须用 root 域排除 cache", xml.contains("domain=\"root\" path=\"cache\""))
            assertFalse(name + " 不得把 cache 写成 file 域", xml.contains("domain=\"file\" path=\"cache\""))
        }
    }

    @Test
    fun dataExtractionRulesCoverCloudBackupAndDeviceTransfer() {
        val xml = extractionRules()
        assertTrue("必须包含 cloud-backup 段", xml.contains("<cloud-backup>"))
        assertTrue("必须包含 device-transfer 段", xml.contains("<device-transfer>"))
        // 两段都要排除 settings prefs（只在其中一段排除等于漏一个出口）
        val cloud = xml.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        val transfer = xml.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        assertTrue("cloud-backup 段必须排除 settings", cloud.contains("wechatai_settings.xml"))
        assertTrue("device-transfer 段必须排除 settings", transfer.contains("wechatai_settings.xml"))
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
