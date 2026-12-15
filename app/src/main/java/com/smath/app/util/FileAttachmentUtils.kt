package com.smath.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Xml
import com.smath.app.data.AttachedFile
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * 解析系统文件选择器（OpenMultipleDocuments）返回的 Uri：
 * - 图片文件自动复制为缓存路径，归入待发送图片列表；
 * - PDF 文件使用系统 PdfRenderer 逐页渲染为白底 JPEG 图片，归入待发送图片列表；
 * - UTF-8 / GB18030 纯文本与代码文件直接读取；
 * - Office Open XML（.docx / .xlsx / .pptx）使用标准库提取纯文本；
 * - 其他二进制文件给出清晰提示，不注入乱码。
 */
object FileAttachmentUtils {

    const val MAX_FILES_PER_MESSAGE = 10
    const val MAX_RAW_BYTES = 10L * 1024 * 1024
    const val MAX_PDF_BYTES = 25L * 1024 * 1024
    const val MAX_PDF_PAGES = 12
    const val MAX_TEXT_CHARS = 120_000
    private const val MAX_ZIP_ENTRY_BYTES = 16 * 1024 * 1024
    private const val PDF_TARGET_LONG_EDGE = 1440f

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private const val XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    private const val PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"

    sealed interface PickOutcome {
        data class Image(val path: String) : PickOutcome
        data class PdfImages(
            val name: String,
            val paths: List<String>,
            val totalPages: Int,
            val truncated: Boolean
        ) : PickOutcome
        data class Document(val file: AttachedFile) : PickOutcome
        data class Unsupported(val name: String, val reason: String) : PickOutcome
    }

    fun readPickedUri(context: Context, uri: Uri): PickOutcome {
        val meta = queryMeta(context, uri)
        val mimeType = context.contentResolver.getType(uri).orEmpty()
        val ext = meta.name.substringAfterLast('.', "").lowercase()

        if (mimeType.startsWith("image/") || ext in IMAGE_EXTENSIONS) {
            val cached = ImageUtils.copyToCache(context, uri)
            return if (cached != null) {
                PickOutcome.Image(cached)
            } else {
                PickOutcome.Unsupported(meta.name, "无法读取这张图片")
            }
        }

        if (ext == "pdf" || mimeType.equals("application/pdf", ignoreCase = true)) {
            if (meta.sizeBytes > MAX_PDF_BYTES) {
                return PickOutcome.Unsupported(meta.name, "PDF 超过 25 MB 上限")
            }
            return renderPdfToImages(context, uri, meta.name)
        }

        if (meta.sizeBytes > MAX_RAW_BYTES) {
            return PickOutcome.Unsupported(meta.name, "文件超过 10 MB 上限")
        }

        val rawBytes = readBoundedBytes(context, uri, MAX_RAW_BYTES)
            ?: return PickOutcome.Unsupported(meta.name, "文件超过 10 MB 上限或无法读取")
        val actualSize = if (meta.sizeBytes > 0L) meta.sizeBytes else rawBytes.size.toLong()

        val extracted = when {
            ext == "docx" || mimeType == DOCX_MIME -> extractDocx(rawBytes)
            ext == "pptx" || mimeType == PPTX_MIME -> extractPptx(rawBytes)
            ext == "xlsx" || mimeType == XLSX_MIME -> extractXlsx(rawBytes)
            else -> decodePlainText(rawBytes)
        }

        if (extracted == null) {
            return PickOutcome.Unsupported(
                meta.name,
                "暂不支持该二进制格式，请上传纯文本、代码、PDF、Office(.docx/.xlsx/.pptx) 或图片"
            )
        }

        val normalized = extracted.replace("\r\n", "\n").replace('\r', '\n')
        if (normalized.isBlank()) {
            return PickOutcome.Unsupported(meta.name, "文件内容为空")
        }

        val truncated = normalized.length > MAX_TEXT_CHARS
        val content = if (truncated) normalized.take(MAX_TEXT_CHARS) else normalized
        return PickOutcome.Document(
            AttachedFile(
                id = UUID.randomUUID().toString(),
                name = meta.name,
                mimeType = mimeType,
                sizeBytes = actualSize,
                content = content,
                truncated = truncated
            )
        )
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun badgeLabel(name: String): String {
        val ext = name.substringAfterLast('.', "").trim()
        return if (ext.isEmpty() || ext == name) "FILE" else ext.uppercase().take(4)
    }

    private fun renderPdfToImages(context: Context, uri: Uri, name: String): PickOutcome {
        val tempPdf = File.createTempFile("smath_pdf_", ".pdf", context.cacheDir)
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempPdf).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_PDF_BYTES) return PickOutcome.Unsupported(name, "PDF 超过 25 MB 上限")
                        output.write(buffer, 0, read)
                    }
                    total > 0L
                }
            } ?: false
            if (!copied) {
                return PickOutcome.Unsupported(name, "无法读取该 PDF 文件")
            }

            pfd = ParcelFileDescriptor.open(tempPdf, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            val totalPages = renderer.pageCount
            if (totalPages <= 0) {
                return PickOutcome.Unsupported(name, "PDF 没有可解析的页面")
            }

            val renderCount = minOf(totalPages, MAX_PDF_PAGES)
            val outDir = ImageUtils.imagesDir(context)
            val batchId = UUID.randomUUID().toString().take(8)
            val paths = mutableListOf<String>()
            for (index in 0 until renderCount) {
                renderer.openPage(index).use { page ->
                    val longEdge = maxOf(page.width.coerceAtLeast(1), page.height.coerceAtLeast(1)).toFloat()
                    val scale = (PDF_TARGET_LONG_EDGE / longEdge).coerceIn(0.25f, 2.5f)
                    val dstW = (page.width * scale).toInt().coerceAtLeast(1)
                    val dstH = (page.height * scale).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val outFile = File(outDir, "pdf_${batchId}_p${index + 1}.jpg")
                        FileOutputStream(outFile).use { fos ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                        }
                        paths += outFile.absolutePath
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            PickOutcome.PdfImages(
                name = name,
                paths = paths,
                totalPages = totalPages,
                truncated = totalPages > renderCount
            )
        } catch (_: SecurityException) {
            PickOutcome.Unsupported(name, "该 PDF 已加密，无法解析")
        } catch (_: Throwable) {
            PickOutcome.Unsupported(name, "无法解析该 PDF 文件")
        } finally {
            runCatching { renderer?.close() }
            runCatching { pfd?.close() }
            runCatching { tempPdf.delete() }
        }
    }

    private data class PickMeta(val name: String, val sizeBytes: Long)

    private fun queryMeta(context: Context, uri: Uri): PickMeta {
        var name: String? = null
        var size = -1L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        val cleanName = name?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "未命名文件"
        return PickMeta(cleanName, size)
    }

    private fun readBoundedBytes(context: Context, uri: Uri, maxBytes: Long): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            readStreamWithLimit(input, maxBytes)
        }
    }.getOrNull()

    private fun readStreamWithLimit(input: InputStream, maxBytes: Long): ByteArray? {
        val buffer = ByteArray(16 * 1024)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun decodePlainText(bytes: ByteArray): String? {
        val probeLen = minOf(bytes.size, 8192)
        for (i in 0 until probeLen) {
            if (bytes[i] == 0.toByte()) return null
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        val decoded = if (utf8.contains('\uFFFD')) {
            val gb = runCatching {
                String(bytes, Charset.forName("GB18030"))
            }.getOrNull()
            if (gb != null && gb.count { it == '\uFFFD' } < utf8.count { it == '\uFFFD' }) {
                gb
            } else {
                utf8
            }
        } else {
            utf8
        }
        return decoded.removePrefix("\uFEFF")
    }

    private fun readZipEntries(zipBytes: ByteArray, filter: (String) -> Boolean): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && filter(entry.name)) {
                    val data = readStreamWithLimit(zis, MAX_ZIP_ENTRY_BYTES.toLong())
                    if (data != null) result[entry.name] = data
                }
                zis.closeEntry()
            }
        }
        return result
    }

    private fun newParser(xmlBytes: ByteArray): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(ByteArrayInputStream(xmlBytes), "UTF-8")
    }

    private fun extractDocx(bytes: ByteArray): String? = runCatching {
        val docXml = readZipEntries(bytes) { it == "word/document.xml" }["word/document.xml"] ?: return null
        val parser = newParser(docXml)
        val sb = StringBuilder()
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "t" -> inText = true
                    "tab" -> sb.append('\t')
                    "br", "cr" -> sb.append('\n')
                }
                XmlPullParser.TEXT -> if (inText) sb.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inText = false
                    "p" -> if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
                }
            }
            event = parser.next()
        }
        sb.toString().trim()
    }.getOrNull()

    private fun extractPptx(bytes: ByteArray): String? = runCatching {
        val slideRegex = Regex("^ppt/slides/slide(\\d+)\\.xml$")
        val entries = readZipEntries(bytes) { slideRegex.matches(it) }
        if (entries.isEmpty()) return null
        val ordered = entries.entries.sortedBy {
            slideRegex.find(it.key)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE
        }
        val sb = StringBuilder()
        ordered.forEach { (name, xml) ->
            val num = slideRegex.find(name)?.groupValues?.getOrNull(1) ?: "?"
            val slideText = extractDrawingText(xml)
            if (slideText.isNotBlank()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append("--- Slide ").append(num).append(" ---\n").append(slideText)
            }
        }
        sb.toString().trim()
    }.getOrNull()

    private fun extractDrawingText(xml: ByteArray): String {
        val parser = newParser(xml)
        val sb = StringBuilder()
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "t" -> inText = true
                    "br" -> sb.append('\n')
                }
                XmlPullParser.TEXT -> if (inText) sb.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inText = false
                    "p" -> if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
                }
            }
            event = parser.next()
        }
        return sb.toString().trim()
    }

    private fun extractXlsx(bytes: ByteArray): String? = runCatching {
        val sheetRegex = Regex("^xl/worksheets/sheet(\\d+)\\.xml$")
        val entries = readZipEntries(bytes) { it == "xl/sharedStrings.xml" || sheetRegex.matches(it) }
        val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseSharedStrings(it) }.orEmpty()
        val sheets = entries.entries
            .filter { sheetRegex.matches(it.key) }
            .sortedBy { sheetRegex.find(it.key)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE }
        if (sheets.isEmpty()) return null

        val sb = StringBuilder()
        sheets.forEach { (name, xml) ->
            val num = sheetRegex.find(name)?.groupValues?.getOrNull(1) ?: "?"
            val sheetText = parseSheet(xml, sharedStrings)
            if (sheetText.isNotBlank()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                if (sheets.size > 1) sb.append("--- Sheet ").append(num).append(" ---\n")
                sb.append(sheetText)
            }
        }
        sb.toString().trim()
    }.getOrNull()

    private fun parseSharedStrings(xml: ByteArray): List<String> {
        val parser = newParser(xml)
        val strings = mutableListOf<String>()
        val current = StringBuilder()
        var inSi = false
        var inText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> {
                        inSi = true
                        current.clear()
                    }
                    "t" -> if (inSi) inText = true
                }
                XmlPullParser.TEXT -> if (inSi && inText) current.append(parser.text.orEmpty())
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inText = false
                    "si" -> {
                        inSi = false
                        strings += current.toString()
                    }
                }
            }
            event = parser.next()
        }
        return strings
    }

    private fun parseSheet(xml: ByteArray, sharedStrings: List<String>): String {
        val parser = newParser(xml)
        val out = StringBuilder()
        val rowValues = mutableListOf<String>()
        var cellType: String? = null
        var cellBuf = StringBuilder()
        var inValue = false
        var inInlineText = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> rowValues.clear()
                    "c" -> {
                        cellType = parser.getAttributeValue(null, "t")
                        cellBuf.clear()
                    }
                    "v" -> inValue = true
                    "t" -> if (cellType == "inlineStr") inInlineText = true
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineText) cellBuf.append(parser.text.orEmpty())
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "c" -> {
                        val raw = cellBuf.toString()
                        val value = when (cellType) {
                            "s" -> raw.trim().toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                            "b" -> if (raw.trim() == "1") "TRUE" else "FALSE"
                            else -> raw
                        }
                        if (value.isNotEmpty()) rowValues += value
                        cellType = null
                    }
                    "row" -> {
                        if (rowValues.isNotEmpty()) {
                            out.append(rowValues.joinToString("\t")).append('\n')
                        }
                    }
                }
            }
            event = parser.next()
        }
        return out.toString().trim()
    }
}
