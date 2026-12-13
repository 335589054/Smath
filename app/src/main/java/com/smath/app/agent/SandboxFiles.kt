package com.smath.app.agent

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.smath.app.SmathAppContext
import java.io.File

/**
 * 文件 Agent 的沙盒：模型只能在这个文件夹（及其子目录）内列出、读取、写入与修改文件。
 *
 * 默认沙盒为共享存储的 Documents/Smath；用户也可以在设置里换成任意文件夹。
 * 访问共享存储需要权限：Android 11+ 为「所有文件访问权限」，Android 10 及以下为读写存储权限。
 */
object SandboxFiles {

    const val DEFAULT_FOLDER_NAME = "Smath"

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /** 单次读取返回给模型的最大字符数，避免把超大文件一次塞进上下文。 */
    private const val MAX_READ_CHARS = 120_000

    /** 允许读取的单个文件最大字节数。 */
    private const val MAX_READ_BYTES = 8L * 1024 * 1024

    /** 单次写入的最大字符数。 */
    private const val MAX_WRITE_CHARS = 2_000_000

    /** 列目录时最多返回的条目数。 */
    private const val MAX_LIST_ENTRIES = 400

    private const val MAX_LIST_DEPTH = 8

    // ───────────────────────── 沙盒位置 ─────────────────────────

    fun defaultRoot(): File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        DEFAULT_FOLDER_NAME
    )

    /** 空字符串表示使用默认沙盒。 */
    fun resolveRoot(customPath: String?): File {
        val clean = customPath?.trim().orEmpty()
        return if (clean.isEmpty()) defaultRoot() else File(clean)
    }

    // ───────────────────────── 权限 ─────────────────────────

    fun hasPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
        }

    /** Android 10 及以下需要申请的运行时权限。 */
    val legacyPermissions: Array<String> = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
    )

    /** Android 11+：跳转到「所有文件访问权限」设置页的 Intent（优先定位到本应用）。 */
    fun allFilesAccessIntents(context: Context): List<Intent> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            listOf(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            )
        } else {
            emptyList()
        }

    /** 确保沙盒文件夹存在；返回 null 表示成功，否则返回错误说明。 */
    fun ensureRoot(root: File): String? = try {
        when {
            root.isDirectory -> null
            root.exists() -> "沙盒路径不是文件夹：${root.absolutePath}"
            root.mkdirs() || root.isDirectory -> null
            else -> "无法创建沙盒文件夹：${root.absolutePath}（可能缺少文件访问权限）"
        }
    } catch (t: Throwable) {
        "无法访问沙盒文件夹：${t.message ?: t.javaClass.simpleName}"
    }

    // ───────────────────────── 文件夹选择 / 打开 ─────────────────────────

    /**
     * 把系统文件夹选择器（OpenDocumentTree）返回的 tree Uri 换算成绝对路径。
     * 只支持本机存储（内部共享存储与 SD 卡/U 盘卷）；云盘等其他提供方返回 null。
     */
    fun treeUriToPath(uri: Uri): String? {
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val colon = docId.indexOf(':')
        if (colon < 0) return null
        val volume = docId.substring(0, colon)
        val relative = docId.substring(colon + 1).trim('/')
        val base = if (volume.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory()
        } else {
            File("/storage/$volume")
        }
        return (if (relative.isEmpty()) base else File(base, relative)).absolutePath
    }

    /** 绝对路径 → externalstorage 文档 id（如 primary:Documents/Smath），无法换算时返回 null。 */
    private fun pathToDocumentId(file: File): String? {
        val path = file.absolutePath.trimEnd('/')
        val primary = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        if (path == primary) return "primary:"
        if (path.startsWith("$primary/")) return "primary:" + path.removePrefix("$primary/")
        val match = Regex("^/storage/([^/]+)(?:/(.*))?$").find(path) ?: return null
        val volume = match.groupValues[1]
        if (volume == "emulated" || volume == "self") return null
        return "$volume:" + match.groupValues[2]
    }

    /** 绝对路径 → externalstorage 文档 Uri（如 content://.../document/primary:Documents/Smath），无法换算时返回 null。 */
    fun documentUri(file: File): Uri? = pathToDocumentId(file)?.let { docId ->
        DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, docId)
    }

    /**
     * 在系统文件管理器里打开沙盒文件夹。依次尝试：
     * 1. 直接定位到该文件夹；2. 交给支持 resource/folder 的第三方文件管理器；3. 打开存储根目录。
     * 全部失败返回 false。
     */
    fun openFolder(context: Context, root: File): Boolean {
        ensureRoot(root)
        val docId = pathToDocumentId(root)
        val docUri = documentUri(root)
        val rootVolume = docId?.substringBefore(':')?.takeIf { it.isNotBlank() } ?: "primary"
        val candidates = buildList {
            if (docUri != null) {
                add(
                    Intent(Intent.ACTION_VIEW).setDataAndType(
                        docUri,
                        DocumentsContract.Document.MIME_TYPE_DIR
                    )
                )
                add(Intent(Intent.ACTION_VIEW).setDataAndType(docUri, "resource/folder"))
            }
            add(
                Intent(Intent.ACTION_VIEW).setDataAndType(
                    DocumentsContract.buildRootUri(EXTERNAL_STORAGE_AUTHORITY, rootVolume),
                    DocumentsContract.Root.MIME_TYPE_ITEM
                )
            )
        }
        for (intent in candidates) {
            intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }

    // ───────────────────────── 工具实现（纯 java.io，可在 JVM 单测） ─────────────────────────

    class SandboxException(message: String) : Exception(message)

    data class Result(val text: String, val ok: Boolean)

    /** 把模型给出的路径解析到沙盒内；越界（../、符号链接逃逸、沙盒外绝对路径）一律拒绝。 */
    fun resolveInside(root: File, rawPath: String?): File {
        val rootCanonical = root.canonicalFile
        val clean = rawPath?.trim().orEmpty().replace('\\', '/')
        if (clean.isEmpty() || clean == "." || clean == "/") return rootCanonical
        val candidate = File(clean).let { file ->
            if (file.isAbsolute) file else File(rootCanonical, clean.trimStart('/'))
        }
        val target = candidate.canonicalFile
        val rootPath = rootCanonical.path
        val prefix = if (rootPath.endsWith(File.separator)) rootPath else rootPath + File.separator
        if (target.path != rootPath && !target.path.startsWith(prefix)) {
            throw SandboxException("路径超出沙盒范围：$rawPath。只能访问沙盒文件夹内的文件。")
        }
        return target
    }

    private fun relativeName(root: File, file: File): String {
        val rootPath = root.canonicalFile.path
        val rel = file.canonicalFile.path.removePrefix(rootPath).trimStart(File.separatorChar)
        return rel.replace(File.separatorChar, '/').ifEmpty { "." }
    }

    private fun checkRoot(root: File) {
        SmathAppContext.get()?.let { ctx ->
            if (!hasPermission(ctx)) {
                throw SandboxException(
                    "尚未授予文件访问权限，无法读写沙盒文件夹。请提醒用户在「设置 - 特殊 Agent - 文件 Agent」中授予文件访问权限。"
                )
            }
        }
        ensureRoot(root)?.let { throw SandboxException(it) }
        if (!root.canRead()) {
            throw SandboxException(
                "无法读取沙盒文件夹 ${root.absolutePath}。请提醒用户在「设置 - 特殊 Agent - 文件 Agent」中授予文件访问权限。"
            )
        }
    }

    fun list(root: File, path: String?, recursive: Boolean): Result {
        checkRoot(root)
        val dir = resolveInside(root, path)
        if (!dir.exists()) throw SandboxException("目录不存在：${relativeName(root, dir)}")
        if (!dir.isDirectory) throw SandboxException("不是目录：${relativeName(root, dir)}（读取文件请用 smath_fs_read）")
        val lines = mutableListOf<String>()
        var truncated = false

        fun walk(current: File, depth: Int) {
            val children = current.listFiles()?.sortedWith(
                compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })
            ) ?: return
            for (child in children) {
                if (lines.size >= MAX_LIST_ENTRIES) {
                    truncated = true
                    return
                }
                val name = relativeName(root, child)
                if (child.isDirectory) {
                    lines += "[目录] $name/"
                    if (recursive && depth < MAX_LIST_DEPTH) walk(child, depth + 1)
                } else {
                    lines += "[文件] $name  (${formatSize(child.length())})"
                }
            }
        }

        walk(dir, 1)
        val header = "沙盒目录 ${relativeName(root, dir)} 的内容" +
            (if (recursive) "（递归）" else "") + "："
        val body = if (lines.isEmpty()) "（空目录）" else lines.joinToString("\n")
        val tail = if (truncated) "\n……条目过多，只显示前 $MAX_LIST_ENTRIES 项；请指定子目录继续查看。" else ""
        return Result("$header\n$body$tail", true)
    }

    fun read(root: File, path: String, startLine: Int?, maxLines: Int?): Result {
        checkRoot(root)
        val file = resolveInside(root, path)
        val name = relativeName(root, file)
        if (!file.exists()) throw SandboxException("文件不存在：$name")
        if (file.isDirectory) throw SandboxException("$name 是目录；列目录请用 smath_fs_list")
        if (file.length() > MAX_READ_BYTES) {
            throw SandboxException("文件过大（${formatSize(file.length())}），超过 ${formatSize(MAX_READ_BYTES)} 的读取上限")
        }
        val bytes = file.readBytes()
        val probe = bytes.copyOf(minOf(bytes.size, 8192))
        if (probe.any { it == 0.toByte() }) {
            throw SandboxException("$name 看起来是二进制文件，无法作为文本读取")
        }
        val allLines = String(bytes, Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .split('\n')
        val total = allLines.size
        val from = (startLine ?: 1).coerceAtLeast(1)
        if (from > total) throw SandboxException("起始行 $from 超出文件总行数 $total")
        val limit = maxLines?.coerceAtLeast(1) ?: Int.MAX_VALUE
        val selected = StringBuilder()
        var lastLine = from - 1
        var truncatedSingleLine = false
        for (index in (from - 1) until total) {
            if (index - (from - 1) >= limit) break
            val line = allLines[index]
            if (selected.isEmpty() && line.length > MAX_READ_CHARS) {
                selected.append(line.take(MAX_READ_CHARS))
                lastLine = index + 1
                truncatedSingleLine = true
                break
            }
            if (selected.length + line.length + 1 > MAX_READ_CHARS && lastLine >= from) break
            if (selected.isNotEmpty()) selected.append('\n')
            selected.append(line)
            lastLine = index + 1
        }
        val header = buildString {
            append("文件 $name（${formatSize(file.length())}，共 $total 行）")
            if (from != 1 || lastLine != total) append("，以下为第 $from–$lastLine 行")
            append("：")
        }
        val tail = when {
            truncatedSingleLine -> "\n……第 $lastLine 行超过 $MAX_READ_CHARS 字符，已截断。" +
                if (lastLine < total) "可用 start_line=${lastLine + 1} 继续读取后续行。" else ""
            lastLine < total -> "\n……未读完，可用 start_line=${lastLine + 1} 继续读取。"
            else -> ""
        }
        return Result("$header\n$selected$tail", true)
    }

    fun write(root: File, path: String, content: String, append: Boolean): Result {
        checkRoot(root)
        if (content.length > MAX_WRITE_CHARS) {
            throw SandboxException("写入内容过长（${content.length} 字符），单次上限 $MAX_WRITE_CHARS 字符")
        }
        val file = resolveInside(root, path)
        val name = relativeName(root, file)
        if (file.canonicalPath == root.canonicalPath) throw SandboxException("需要指定文件名")
        if (file.isDirectory) throw SandboxException("$name 是目录，不能写入")
        val parent = file.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
            throw SandboxException("无法创建目录：${relativeName(root, parent)}")
        }
        val existed = file.exists()
        if (append) file.appendText(content, Charsets.UTF_8) else file.writeText(content, Charsets.UTF_8)
        val action = when {
            append && existed -> "已追加"
            existed -> "已覆盖写入"
            else -> "已创建"
        }
        return Result(
            "$action $name：写入 ${content.length} 个字符，当前文件大小 ${formatSize(file.length())}",
            true
        )
    }

    fun edit(root: File, path: String, oldText: String, newText: String, replaceAll: Boolean): Result {
        checkRoot(root)
        if (oldText.isEmpty()) throw SandboxException("old_text 不能为空；新建或整体覆盖文件请用 smath_fs_write")
        val file = resolveInside(root, path)
        val name = relativeName(root, file)
        if (!file.isFile) throw SandboxException("文件不存在：$name")
        if (file.length() > MAX_READ_BYTES) throw SandboxException("文件过大，无法编辑")
        val original = file.readText(Charsets.UTF_8)
        // 模型给出的片段通常是 \n 换行；文件若是 \r\n，先按 \n 匹配再还原。
        val crlf = original.contains("\r\n")
        val text = if (crlf) original.replace("\r\n", "\n") else original
        val target = oldText.replace("\r\n", "\n")
        val replacement = newText.replace("\r\n", "\n")
        val count = countOccurrences(text, target)
        if (count == 0) {
            throw SandboxException("在 $name 中没有找到 old_text。请先用 smath_fs_read 读取最新内容，并逐字复制要替换的片段（包括空格和缩进）。")
        }
        if (count > 1 && !replaceAll) {
            throw SandboxException("old_text 在 $name 中出现了 $count 次。请加入更多上下文使其唯一，或设置 replace_all=true 全部替换。")
        }
        val updated = if (replaceAll) text.replace(target, replacement) else text.replaceFirst(target, replacement)
        file.writeText(if (crlf) updated.replace("\n", "\r\n") else updated, Charsets.UTF_8)
        return Result(
            "已修改 $name：替换 ${if (replaceAll) count else 1} 处，当前文件大小 ${formatSize(file.length())}",
            true
        )
    }

    private fun countOccurrences(text: String, target: String): Int {
        var count = 0
        var index = text.indexOf(target)
        while (index >= 0) {
            count += 1
            index = text.indexOf(target, index + target.length)
        }
        return count
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
