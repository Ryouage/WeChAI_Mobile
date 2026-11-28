package com.wechatai.app.deploy

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 把内置的 WAuxiliary 插件部署到微信的外部插件目录 / 导出 zip */
object PluginDeployer {

    const val PLUGIN_NAME = "WeChatAI"
    const val ASSET_ROOT = "waplugin/WeChatAI"

    data class Result(val ok: Boolean, val message: String, val path: String = "")

    /** 微信/WAuxiliary 插件目录候选 */
    fun candidateDirs(context: Context): List<File> {
        val list = ArrayList<File>()
        val ext = Environment.getExternalStorageDirectory()
        list.add(File(ext, "Android/media/com.tencent.mm/WAuxiliary/Plugin"))
        list.add(File("/storage/emulated/0/Android/media/com.tencent.mm/WAuxiliary/Plugin"))
        list.add(File(ext, "WAuxiliary/Plugin"))
        return list.distinct()
    }

    fun waPluginDir(context: Context): File? = candidateDirs(context).firstOrNull { it.isDirectory || it.parentFile?.isDirectory == true }

    fun installedVersion(context: Context): String? {
        val dir = waPluginDir(context) ?: return null
        val info = File(File(dir, PLUGIN_NAME), "info.prop")
        if (!info.exists()) return null
        return runCatching {
            info.readLines().firstOrNull { it.trim().startsWith("version") }?.substringAfter("=")?.trim()
        }.getOrNull()
    }

    /**
     * P3-8：解析 info.prop 文本里的 `version = x.y.z` 行（key 按首个 `=` 前的精确匹配，trim 后比较）。
     * 找不到或为空返回 null——调用方回退 "unknown"，绝不回退到任何硬编码旧版本号。
     */
    fun parseVersion(infoPropText: String): String? {
        for (rawLine in infoPropText.lineSequence()) {
            val line = rawLine.trim()
            if (!line.contains("=")) continue
            val key = line.substringBefore("=").trim()
            if (key == "version") {
                val value = line.substringAfter("=").trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    /** 内置插件副本（preBuild 从 plugin/WeChatAI 同步进 assets）的实际版本；读不到时回退 "unknown" */
    fun bundledVersion(context: Context): String {
        return runCatching {
            context.assets.open("$ASSET_ROOT/info.prop").bufferedReader(Charsets.UTF_8).use { reader ->
                parseVersion(reader.readText())
            }
        }.getOrNull() ?: "unknown"
    }

    fun needsStoragePermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return !Environment.isExternalStorageManager()
        }
        return context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun deploy(context: Context): Result {
        val dir = waPluginDir(context)
            ?: return Result(false, "未找到微信/WAuxiliary 插件目录。请先安装并启用 WAuxiliary，打开一次微信后再试。")
        return try {
            val target = File(dir, PLUGIN_NAME)
            if (target.exists()) target.deleteRecursively()
            target.mkdirs()
            copyAssetDir(context, ASSET_ROOT, target)
            // P3-8：VERSION 文件记录实际内置插件版本（读 assets info.prop），不再硬编码
            File(target, "VERSION").writeText(bundledVersion(context))
            Result(true, "插件已部署到 " + target.absolutePath, target.absolutePath)
        } catch (e: Exception) {
            Result(false, "部署失败: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    fun exportZip(context: Context): Result {
        val outDir = File(Environment.getExternalStorageDirectory(), "Download")
        if (!outDir.exists()) outDir.mkdirs()
        // P3-8：导出文件名带实际内置插件版本（读 assets info.prop），不再硬编码
        val out = File(outDir, "WeChatAI-Plugin-" + bundledVersion(context) + ".zip")
        return try {
            ZipOutputStream(FileOutputStream(out)).use { zos ->
                writeAssetDirToZip(context, ASSET_ROOT, PLUGIN_NAME, zos)
            }
            Result(true, "插件包已导出: " + out.absolutePath, out.absolutePath)
        } catch (e: Exception) {
            Result(false, "导出失败: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    fun openAllFilesAccessSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                        .setData(android.net.Uri.parse("package:" + context.packageName))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    private fun copyAssetDir(context: Context, assetPath: String, target: File) {
        val children = context.assets.list(assetPath) ?: emptyArray()
        if (children.isEmpty()) {
            context.assets.open(assetPath).use { input -> FileOutputStream(File(target.path)).use { input.copyTo(it) } }
            return
        }
        if (!target.exists()) target.mkdirs()
        for (child in children) {
            copyAssetDir(context, assetPath + "/" + child, File(target, child))
        }
    }

    private fun writeAssetDirToZip(context: Context, assetPath: String, zipPath: String, zos: ZipOutputStream) {
        val children = context.assets.list(assetPath) ?: emptyArray()
        if (children.isEmpty()) {
            zos.putNextEntry(ZipEntry(zipPath))
            context.assets.open(assetPath).use { it.copyTo(zos) }
            zos.closeEntry()
            return
        }
        for (child in children) {
            writeAssetDirToZip(context, assetPath + "/" + child, zipPath + "/" + child, zos)
        }
    }
}
