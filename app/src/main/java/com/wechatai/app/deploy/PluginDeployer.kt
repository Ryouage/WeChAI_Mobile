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
    private const val VERSION = "1.0.0"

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
            File(target, "VERSION").writeText(VERSION)
            Result(true, "插件已部署到 " + target.absolutePath, target.absolutePath)
        } catch (e: Exception) {
            Result(false, "部署失败: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    fun exportZip(context: Context): Result {
        val outDir = File(Environment.getExternalStorageDirectory(), "Download")
        if (!outDir.exists()) outDir.mkdirs()
        val out = File(outDir, "WeChatAI-Plugin-" + VERSION + ".zip")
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
