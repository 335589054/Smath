package com.smath.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Xml
import androidx.exifinterface.media.ExifInterface
import com.smath.app.data.AttachedFile
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/**
 * 解析系统文件选择器（OpenMultipleDocuments）返回的 Uri：
 * - 图片文件自动复制为缓存路径，归入待发送图片列表；
 * - PDF 文件使用系统 PdfRenderer 逐页渲染为白底 JPEG 图片，归入待发送图片列表；
 * - UTF-8 / GB18030 纯文本与代码文件直接读取；
 * - Office Open XML（.docx / .xlsx / .pptx）使用标准库提取正文，其中 .docx 同时按阅读顺序提取内嵌图片；
 * - 其他二进制文件给出清晰提示，不注入乱码。
 */
object FileAttachmentUtils {

    const val MAX_FILES_PER_MESSAGE = 10
    const val MAX_RAW_BYTES = 10L * 1024 * 1024
    const val MAX_PDF_BYTES = 25L * 1024 * 1024
    const val MAX_DOCX_BYTES = 25L * 1024 * 1024
    const val MAX_PDF_PAGES = 12
    const val MAX_DOCX_IMAGES = 20
    const val MAX_TEXT_CHARS = 120_000
    private const val MAX_ZIP_ENTRY_BYTES = 16 * 1024 * 1024
    private const val PDF_TARGET_LONG_EDGE = 1440f
    private const val DOCX_IMAGE_MAX_EDGE = 2048

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    private val NON_IMAGE_MEDIA_EXTENSIONS = setOf(
        "mp3", "wav", "m4a", "aac", "ogg", "flac", "wma",
        "mp4", "avi", "mov", "wmv", "mkv", "webm", "m4v",
        "xml", "rels", "ole", "xls", "xlsx", "ppt", "pptx", "doc", "docx", "pdf"
    )
    private val RASTER_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "ico")
    private const val DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private const val DOCM_MIME = "application/vnd.ms-word.document.macroEnabled.12"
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
        data class Document(
            val file: AttachedFile? = null,
            val name: String = file?.name.orEmpty(),
            val imagePaths: List<String> = emptyList(),
            val totalImages: Int = imagePaths.size,
            val imagesTruncated: Boolean = false,
            val skippedImages: Int = 0
        ) : PickOutcome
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

        val isDocx = ext == "docx" || ext == "docm" ||
            mimeType.equals(DOCX_MIME, ignoreCase = true) ||
            mimeType.equals(DOCM_MIME, ignoreCase = true)
        if (isDocx) {
            if (meta.sizeBytes > MAX_DOCX_BYTES) {
                return PickOutcome.Unsupported(meta.name, "Word 文档超过 25 MB 上限")
            }
            return readDocxAttachment(context, uri, meta, mimeType)
        }

        if (meta.sizeBytes > MAX_RAW_BYTES) {
            return PickOutcome.Unsupported(meta.name, "文件超过 10 MB 上限")
        }

        val rawBytes = readBoundedBytes(context, uri, MAX_RAW_BYTES)
            ?: return PickOutcome.Unsupported(meta.name, "文件超过 10 MB 上限或无法读取")
        val actualSize = if (meta.sizeBytes > 0L) meta.sizeBytes else rawBytes.size.toLong()

        val extracted = when {
            ext == "pptx" || mimeType.equals(PPTX_MIME, ignoreCase = true) -> extractPptx(rawBytes)
            ext == "xlsx" || mimeType.equals(XLSX_MIME, ignoreCase = true) -> extractXlsx(rawBytes)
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
            file = AttachedFile(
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
        setInput(ByteArrayInputStream(xmlBytes), null)
    }

    private fun readDocxAttachment(
        context: Context,
        uri: Uri,
        meta: PickMeta,
        mimeType: String
    ): PickOutcome {
        val tempDocx = File.createTempFile("smath_docx_", ".docx", context.cacheDir)
        val createdImageFiles = mutableListOf<File>()
        return try {
            val copiedBytes = copyUriToTempFile(context, uri, tempDocx, MAX_DOCX_BYTES)
                ?: return PickOutcome.Unsupported(meta.name, "Word 文档超过 25 MB 上限或无法读取")
            if (copiedBytes <= 0L) {
                return PickOutcome.Unsupported(meta.name, "文件内容为空")
            }
            val actualSize = if (meta.sizeBytes > 0L) meta.sizeBytes else copiedBytes

            val zipFile = try {
                ZipFile(tempDocx)
            } catch (_: ZipException) {
                return if (isOle2Header(tempDocx)) {
                    PickOutcome.Unsupported(meta.name, "该 Word 文档已加密或为旧版 .doc 格式，暂不支持解析")
                } else {
                    PickOutcome.Unsupported(meta.name, "无法解析该 Word 文档（文件可能已损坏）")
                }
            }

            zipFile.use { zip ->
                extractDocxFromZip(
                    context = context,
                    zip = zip,
                    name = meta.name,
                    mimeType = mimeType.ifBlank { DOCX_MIME },
                    actualSize = actualSize,
                    createdImageFiles = createdImageFiles
                )
            }
        } catch (_: Throwable) {
            createdImageFiles.forEach { runCatching { it.delete() } }
            PickOutcome.Unsupported(meta.name, "无法解析该 Word 文档")
        } finally {
            runCatching { tempDocx.delete() }
        }
    }

    private fun copyUriToTempFile(context: Context, uri: Uri, dst: File, maxBytes: Long): Long? {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dst).use { output ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    output.write(buffer, 0, read)
                }
                total
            }
        }
    }

    private fun isOle2Header(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val header = ByteArray(4)
            if (input.read(header) < 4) return false
            header[0] == 0xD0.toByte() &&
                header[1] == 0xCF.toByte() &&
                header[2] == 0x11.toByte() &&
                header[3] == 0xE0.toByte()
        }
    }.getOrDefault(false)

    private data class OoxmlRel(
        val id: String,
        val type: String,
        val target: String
    ) {
        val isImage: Boolean
            get() = type.endsWith("/image", ignoreCase = true) ||
                type.endsWith("/hdphoto", ignoreCase = true)
    }

    private sealed interface DocxImageOutcome {
        data class Extracted(val index: Int) : DocxImageOutcome
        data class Truncated(val index: Int) : DocxImageOutcome
        data object Unsupported : DocxImageOutcome
        data object Missing : DocxImageOutcome
    }

    private class AltContentFrame(
        var inChoice: Boolean = false,
        var inFallback: Boolean = false,
        var choiceSeen: Boolean = false,
        var choiceHadContent: Boolean = false
    )

    private fun extractDocxFromZip(
        context: Context,
        zip: ZipFile,
        name: String,
        mimeType: String,
        actualSize: Long,
        createdImageFiles: MutableList<File>
    ): PickOutcome {
        val entriesByNorm = LinkedHashMap<String, ZipEntry>()
        val entriesByLower = LinkedHashMap<String, ZipEntry>()
        val rawEntries = zip.entries()
        while (rawEntries.hasMoreElements()) {
            val entry = rawEntries.nextElement()
            if (entry.isDirectory) continue
            val norm = normalizeZipPath(entry.name)
            if (norm.isEmpty()) continue
            entriesByNorm[norm] = entry
            entriesByLower.putIfAbsent(norm.lowercase(Locale.ROOT), entry)
        }

        fun findEntry(path: String): Pair<String, ZipEntry>? {
            val norm = normalizeZipPath(path)
            if (norm.isEmpty()) return null
            entriesByNorm[norm]?.let { return norm to it }
            entriesByLower[norm.lowercase(Locale.ROOT)]?.let { return normalizeZipPath(it.name) to it }
            val decoded = runCatching {
                URLDecoder.decode(norm.replace("+", "%2B"), "UTF-8")
            }.getOrNull()
            if (!decoded.isNullOrEmpty() && decoded != norm) {
                entriesByNorm[decoded]?.let { return decoded to it }
                entriesByLower[decoded.lowercase(Locale.ROOT)]?.let { return normalizeZipPath(it.name) to it }
            }
            return null
        }

        fun readEntryBytes(entry: ZipEntry): ByteArray? = runCatching {
            zip.getInputStream(entry).use { input ->
                readStreamWithLimit(input, MAX_ZIP_ENTRY_BYTES.toLong())
            }
        }.getOrNull()

        val rootRels = findEntry("_rels/.rels")
            ?.let { (_, entry) -> readEntryBytes(entry) }
            ?.let { parseRelationships(it, "") }
            .orEmpty()
        val declaredMainDoc = rootRels.values
            .firstOrNull { it.type.endsWith("/officeDocument", ignoreCase = true) }
            ?.target
        val mainDocFound = declaredMainDoc?.let { findEntry(it) } ?: findEntry("word/document.xml")
            ?: return PickOutcome.Unsupported(name, "无法解析该 Word 文档")
        val (mainDocPath, mainDocEntry) = mainDocFound
        val mainDocXml = readEntryBytes(mainDocEntry)
            ?: return PickOutcome.Unsupported(name, "无法读取该 Word 文档内容")
        val mainDocRels = findEntry(relsPathForPart(mainDocPath))
            ?.let { (_, entry) -> readEntryBytes(entry) }
            ?.let { parseRelationships(it, parentDirOf(mainDocPath)) }
            .orEmpty()

        val outDir = ImageUtils.imagesDir(context)
        val batchId = UUID.randomUUID().toString().take(8)
        val extractedPaths = mutableListOf<String>()
        val extractedByMediaKey = LinkedHashMap<String, Int>()
        val truncatedMediaKeys = LinkedHashSet<String>()
        val failedMediaKeys = LinkedHashSet<String>()
        val ignoredCompanionKeys = LinkedHashSet<String>()

        fun registerMediaTarget(targetPath: String): DocxImageOutcome {
            val found = findEntry(targetPath) ?: return DocxImageOutcome.Missing
            val (normPath, entry) = found
            val key = normPath.lowercase(Locale.ROOT)
            extractedByMediaKey[key]?.let { return DocxImageOutcome.Extracted(it) }
            if (key in truncatedMediaKeys) {
                val idx = extractedPaths.size + truncatedMediaKeys.indexOf(key) + 1
                return DocxImageOutcome.Truncated(idx)
            }
            if (key in failedMediaKeys) return DocxImageOutcome.Unsupported

            val ext = normPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext in NON_IMAGE_MEDIA_EXTENSIONS) return DocxImageOutcome.Missing

            if (extractedPaths.size >= MAX_DOCX_IMAGES) {
                val likelyDecodable = if (ext in RASTER_IMAGE_EXTENSIONS) {
                    true
                } else {
                    val probe = readEntryBytes(entry)
                    probe != null && canDecodeDocxImage(probe)
                }
                return if (likelyDecodable) {
                    truncatedMediaKeys += key
                    DocxImageOutcome.Truncated(extractedPaths.size + truncatedMediaKeys.size)
                } else {
                    if (ext != "svg") failedMediaKeys += key
                    DocxImageOutcome.Unsupported
                }
            }

            val bytes = readEntryBytes(entry)
            if (bytes == null || bytes.isEmpty()) {
                if (ext != "svg") failedMediaKeys += key
                return DocxImageOutcome.Unsupported
            }
            val nextIndex = extractedPaths.size + 1
            val outFile = File(outDir, "docx_${batchId}_$nextIndex.jpg")
            return if (decodeAndSaveDocxImage(bytes, outFile)) {
                extractedPaths += outFile.absolutePath
                createdImageFiles += outFile
                extractedByMediaKey[key] = nextIndex
                DocxImageOutcome.Extracted(nextIndex)
            } else {
                runCatching { outFile.delete() }
                if (ext != "svg") failedMediaKeys += key
                DocxImageOutcome.Unsupported
            }
        }

        val sb = StringBuilder()
        var hasRealText = false

        fun parseWordXmlPart(
            xmlBytes: ByteArray,
            rels: Map<String, OoxmlRel>,
            skipSeparatorNotes: Boolean = false
        ) {
            val parser = newParser(xmlBytes)
            val altStack = ArrayDeque<AltContentFrame>()
            var skipDepth = 0
            var inText = false

            fun markChoiceProduced() {
                for (frame in altStack) {
                    if (frame.inChoice) frame.choiceHadContent = true
                }
            }

            fun insideChoice(): Boolean = altStack.any { it.inChoice }

            fun emitImagePlaceholder(text: String) {
                if (sb.isNotEmpty() && sb.endsWith(']')) sb.append(' ')
                sb.append(text)
            }

            fun handleImageRelId(relId: String?, requireImageRel: Boolean = false) {
                if (relId.isNullOrBlank()) return
                val rel = rels[relId] ?: return
                if (requireImageRel && !rel.isImage && !isMediaPath(rel.target)) return
                when (val outcome = registerMediaTarget(rel.target)) {
                    is DocxImageOutcome.Extracted -> {
                        emitImagePlaceholder("[图片 ${outcome.index}]")
                        markChoiceProduced()
                    }
                    is DocxImageOutcome.Truncated -> {
                        emitImagePlaceholder("[图片 ${outcome.index}（超出上限未提取）]")
                        markChoiceProduced()
                    }
                    DocxImageOutcome.Unsupported -> {
                        if (!insideChoice()) {
                            emitImagePlaceholder("[图片（暂不支持该格式）]")
                        }
                    }
                    DocxImageOutcome.Missing -> Unit
                }
            }

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (skipDepth > 0) {
                    when (event) {
                        XmlPullParser.START_TAG -> skipDepth++
                        XmlPullParser.END_TAG -> skipDepth--
                    }
                    event = parser.next()
                    continue
                }
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.orEmpty()
                        when {
                            tag == "AlternateContent" -> altStack.addLast(AltContentFrame())
                            tag == "Choice" && altStack.isNotEmpty() -> {
                                val frame = altStack.last()
                                if (frame.choiceSeen && frame.choiceHadContent) {
                                    skipDepth = 1
                                } else {
                                    frame.choiceSeen = true
                                    frame.inChoice = true
                                }
                            }
                            tag == "Fallback" && altStack.isNotEmpty() -> {
                                val frame = altStack.last()
                                if (frame.choiceHadContent) {
                                    skipDepth = 1
                                } else {
                                    frame.inFallback = true
                                }
                            }
                            tag == "del" -> skipDepth = 1
                            skipSeparatorNotes && (tag == "footnote" || tag == "endnote") -> {
                                val noteType = findXmlAttr(parser, "type")
                                if (noteType == "separator" ||
                                    noteType == "continuationSeparator" ||
                                    noteType == "continuationNotice"
                                ) {
                                    skipDepth = 1
                                }
                            }
                            tag == "svgBlip" -> {
                                val relId = findXmlAttr(parser, "embed") ?: findXmlAttr(parser, "link")
                                val target = relId?.let { rels[it]?.target }
                                target?.let { findEntry(it) }?.let { (norm, _) ->
                                    ignoredCompanionKeys += norm.lowercase(Locale.ROOT)
                                }
                            }
                            tag == "blip" -> {
                                val relId = findXmlAttr(parser, "embed") ?: findXmlAttr(parser, "link")
                                handleImageRelId(relId, requireImageRel = false)
                            }
                            tag.equals("imagedata", ignoreCase = true) -> {
                                val relId = findXmlAttr(parser, "id", requireNamespace = true)
                                    ?: findXmlAttr(parser, "relid")
                                    ?: findXmlAttr(parser, "embed")
                                    ?: findXmlAttr(parser, "link")
                                handleImageRelId(relId, requireImageRel = false)
                            }
                            tag == "fill" && parser.namespace.orEmpty().contains("vml", ignoreCase = true) -> {
                                val relId = findXmlAttr(parser, "id", requireNamespace = true)
                                    ?: findXmlAttr(parser, "relid")
                                handleImageRelId(relId, requireImageRel = true)
                            }
                            tag == "t" -> inText = true
                            tag == "tab" -> sb.append('\t')
                            tag == "br" || tag == "cr" -> sb.append('\n')
                        }
                    }
                    XmlPullParser.TEXT -> if (inText) {
                        val txt = parser.text.orEmpty()
                        if (txt.isNotEmpty()) {
                            sb.append(txt)
                            if (txt.isNotBlank()) {
                                hasRealText = true
                                markChoiceProduced()
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.orEmpty()
                        when {
                            tag == "t" -> inText = false
                            tag == "p" -> if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
                            tag == "Choice" && altStack.isNotEmpty() -> altStack.last().inChoice = false
                            tag == "Fallback" && altStack.isNotEmpty() -> altStack.last().inFallback = false
                            tag == "AlternateContent" && altStack.isNotEmpty() -> altStack.removeLast()
                        }
                    }
                }
                event = parser.next()
            }
        }

        // 1. 按阅读顺序解析主文档正文与内嵌图片
        parseWordXmlPart(mainDocXml, mainDocRels)

        // 2. 补充解析脚注与尾注（常含补充公式或附图）
        val noteParts = mainDocRels.values
            .filter {
                it.type.endsWith("/footnotes", ignoreCase = true) ||
                    it.type.endsWith("/endnotes", ignoreCase = true)
            }
            .map { it.target }
            .distinct()
        for (noteTarget in noteParts) {
            val found = findEntry(noteTarget) ?: continue
            val (noteNorm, noteEntry) = found
            val noteXml = readEntryBytes(noteEntry) ?: continue
            val noteRels = findEntry(relsPathForPart(noteNorm))
                ?.let { (_, entry) -> readEntryBytes(entry) }
                ?.let { parseRelationships(it, parentDirOf(noteNorm)) }
                .orEmpty()
            val beforeLen = sb.length
            if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
            runCatching { parseWordXmlPart(noteXml, noteRels, skipSeparatorNotes = true) }
            if (sb.length == beforeLen + 1 && sb.endsWith('\n')) {
                sb.setLength(beforeLen)
            }
        }

        // 3. 兜底扫描 word/media/ 下尚未被正文引用的内嵌图片（如页眉页脚、SmartArt、图表或非标准引用）
        val remainingMedia = entriesByNorm.keys
            .filter { path ->
                val lower = path.lowercase(Locale.ROOT)
                if (!isMediaPath(lower)) return@filter false
                if (lower in extractedByMediaKey ||
                    lower in truncatedMediaKeys ||
                    lower in failedMediaKeys ||
                    lower in ignoredCompanionKeys
                ) {
                    return@filter false
                }
                val ext = lower.substringAfterLast('.', "")
                ext != "svg" && ext !in NON_IMAGE_MEDIA_EXTENSIONS
            }
            .sortedWith(::naturalCompare)

        for (mediaPath in remainingMedia) {
            when (val outcome = registerMediaTarget(mediaPath)) {
                is DocxImageOutcome.Extracted -> {
                    if (hasRealText) {
                        if (sb.isNotEmpty() && !sb.endsWith('\n')) sb.append('\n')
                        sb.append("[图片 ${outcome.index}]\n")
                    }
                }
                is DocxImageOutcome.Truncated -> Unit
                DocxImageOutcome.Unsupported -> Unit
                DocxImageOutcome.Missing -> Unit
            }
        }

        val extractedCount = extractedPaths.size
        val totalImages = extractedCount + truncatedMediaKeys.size
        val imagesTruncated = truncatedMediaKeys.isNotEmpty()
        val skippedImages = failedMediaKeys.size

        if (!hasRealText && extractedCount == 0) {
            return if (skippedImages > 0) {
                PickOutcome.Unsupported(
                    name,
                    "文档不含可读取文本，且内嵌的 $skippedImages 张图片为暂不支持的矢量格式"
                )
            } else {
                PickOutcome.Unsupported(name, "文件内容为空")
            }
        }

        if (!hasRealText) {
            return PickOutcome.Document(
                file = null,
                name = name,
                imagePaths = extractedPaths,
                totalImages = totalImages,
                imagesTruncated = imagesTruncated,
                skippedImages = skippedImages
            )
        }

        val normalized = sb.toString().replace("\r\n", "\n").replace('\r', '\n').trim()
        val imageNote = buildString {
            if (extractedCount > 0) {
                val range = if (extractedCount == 1) "[图片 1]" else "[图片 1]–[图片 $extractedCount]"
                append("\n\n[注：")
                if (imagesTruncated) {
                    append("文档共含 $totalImages 张内嵌图片，已按顺序提取前 $extractedCount 张为随附图片（对应正文中的 $range），其余未附带")
                } else {
                    append("文档内嵌的 $extractedCount 张图片已按顺序提取为随附图片，对应正文中的 $range")
                }
                if (skippedImages > 0) {
                    append("；另有 $skippedImages 张暂不支持解析的格式图片未提取")
                }
                append("]")
            } else if (skippedImages > 0) {
                append("\n\n[注：文档包含 $skippedImages 张暂不支持解析的矢量/特殊格式图片，未能提取]")
            }
        }

        val maxBodyChars = (MAX_TEXT_CHARS - imageNote.length).coerceAtLeast(1000)
        val truncated = normalized.length > maxBodyChars
        val content = (if (truncated) normalized.take(maxBodyChars) else normalized) + imageNote
        return PickOutcome.Document(
            file = AttachedFile(
                id = UUID.randomUUID().toString(),
                name = name,
                mimeType = mimeType,
                sizeBytes = actualSize,
                content = content,
                truncated = truncated
            ),
            name = name,
            imagePaths = extractedPaths,
            totalImages = totalImages,
            imagesTruncated = imagesTruncated,
            skippedImages = skippedImages
        )
    }

    private fun parseRelationships(xmlBytes: ByteArray, baseDir: String): Map<String, OoxmlRel> {
        val result = LinkedHashMap<String, OoxmlRel>()
        runCatching {
            val parser = newParser(xmlBytes)
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                    val id = findXmlAttr(parser, "Id")
                    val type = findXmlAttr(parser, "Type").orEmpty()
                    val target = findXmlAttr(parser, "Target").orEmpty()
                    val targetMode = findXmlAttr(parser, "TargetMode").orEmpty()
                    if (!id.isNullOrBlank() &&
                        target.isNotBlank() &&
                        !targetMode.equals("External", ignoreCase = true)
                    ) {
                        val resolved = resolveOpcPath(baseDir, target)
                        if (resolved.isNotEmpty()) {
                            result[id] = OoxmlRel(id = id, type = type, target = resolved)
                        }
                    }
                }
                event = parser.next()
            }
        }
        return result
    }

    private fun findXmlAttr(
        parser: XmlPullParser,
        localName: String,
        requireNamespace: Boolean = false
    ): String? {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i).equals(localName, ignoreCase = true)) {
                if (!requireNamespace || !parser.getAttributeNamespace(i).isNullOrEmpty()) {
                    val value = parser.getAttributeValue(i)
                    if (!value.isNullOrBlank()) return value
                }
            }
        }
        return null
    }

    private fun normalizeZipPath(path: String): String =
        path.replace('\\', '/').trimStart('/').trim()

    private fun parentDirOf(path: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx < 0) "" else path.substring(0, idx + 1)
    }

    private fun relsPathForPart(partPath: String): String {
        val dir = parentDirOf(partPath)
        val fileName = partPath.substringAfterLast('/')
        return "${dir}_rels/$fileName.rels"
    }

    private fun resolveOpcPath(baseDir: String, target: String): String {
        val normalizedTarget = target.trim().replace('\\', '/')
        val combined = if (normalizedTarget.startsWith("/")) {
            normalizedTarget.trimStart('/')
        } else {
            val prefix = baseDir.trimStart('/')
            if (prefix.isEmpty()) normalizedTarget else "${prefix.trimEnd('/')}/$normalizedTarget"
        }
        val stack = ArrayDeque<String>()
        for (segment in combined.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(segment)
            }
        }
        return stack.joinToString("/")
    }

    private fun isMediaPath(path: String): Boolean {
        val lower = normalizeZipPath(path).lowercase(Locale.ROOT)
        return lower.startsWith("word/media/") ||
            lower.startsWith("media/") ||
            lower.contains("/media/")
    }

    private fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val startI = i
                val startJ = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val numA = a.substring(startI, i).trimStart('0')
                val numB = b.substring(startJ, j).trimStart('0')
                if (numA.length != numB.length) return numA.length.compareTo(numB.length)
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return a.length.compareTo(b.length)
    }

    private fun canDecodeDocxImage(bytes: ByteArray): Boolean {
        val bmp = decodeDocxBitmap(bytes) ?: return false
        val valid = bmp.width > 1 && bmp.height > 1
        if (!bmp.isRecycled) bmp.recycle()
        return valid
    }

    private fun decodeAndSaveDocxImage(bytes: ByteArray, outFile: File): Boolean {
        val decoded = decodeDocxBitmap(bytes) ?: return false
        if (decoded.width <= 1 || decoded.height <= 1) {
            if (!decoded.isRecycled) decoded.recycle()
            return false
        }
        var outBitmap: Bitmap? = null
        return try {
            val whiteBacked = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
            outBitmap = whiteBacked
            val canvas = Canvas(whiteBacked)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(decoded, 0f, 0f, null)
            FileOutputStream(outFile).use { fos ->
                if (!whiteBacked.compress(Bitmap.CompressFormat.JPEG, 90, fos)) {
                    runCatching { outFile.delete() }
                    return false
                }
            }
            true
        } catch (_: Throwable) {
            runCatching { outFile.delete() }
            false
        } finally {
            outBitmap?.let { if (!it.isRecycled) it.recycle() }
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    private fun decodeDocxBitmap(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        decodeNativeBitmap(bytes)?.let { return it }
        extractRasterFromEmf(bytes)?.let { return it }
        extractRasterFromWmf(bytes)?.let { return it }
        return null
    }

    private fun decodeNativeBitmap(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= 28) {
            val decoded = runCatching {
                val source = android.graphics.ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val longEdge = maxOf(w, h)
                    if (longEdge > DOCX_IMAGE_MAX_EDGE) {
                        val scale = DOCX_IMAGE_MAX_EDGE.toFloat() / longEdge
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return@runCatching null
            var sample = 1
            while (maxOf(rawW, rawH) / sample > DOCX_IMAGE_MAX_EDGE * 2) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return@runCatching null
            bmp = rotateForExif(bytes, bmp)
            val longEdge = maxOf(bmp.width, bmp.height)
            if (longEdge > DOCX_IMAGE_MAX_EDGE) {
                val scale = DOCX_IMAGE_MAX_EDGE.toFloat() / longEdge
                val scaled = Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).roundToInt().coerceAtLeast(1),
                    (bmp.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== bmp) bmp.recycle()
                scaled
            } else {
                bmp
            }
        }.getOrNull()
    }

    private fun rotateForExif(bytes: ByteArray, bitmap: Bitmap): Bitmap {
        return try {
            val exif = ExifInterface(ByteArrayInputStream(bytes))
            val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            val degrees = when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (degrees == 0f) bitmap else {
                val matrix = Matrix().apply { postRotate(degrees) }
                val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (rotated !== bitmap) bitmap.recycle()
                rotated
            }
        } catch (_: Throwable) {
            bitmap
        }
    }

    /** 尝试从 EMF / EMF+ 包装的位图记录（EMR_COMMENT_EMFPLUS、EMR_STRETCHDIBITS、EMR_BITBLT 等）中恢复光栅图。 */
    private fun extractRasterFromEmf(bytes: ByteArray): Bitmap? = runCatching {
        if (bytes.size < 88) return null
        if (le32(bytes, 0) != 1) return null
        if (le32(bytes, 40) != 0x464D4520) return null // " EMF"

        val emfPlusStream = ByteArrayOutputStream()
        var dibFallback: Bitmap? = null
        var offset = 0
        while (offset + 8 <= bytes.size) {
            val recType = le32(bytes, offset)
            val recSize = le32(bytes, offset + 4)
            if (recSize < 8 || (recSize and 3) != 0 || offset.toLong() + recSize > bytes.size) break

            when (recType) {
                70 -> { // EMR_COMMENT
                    if (recSize >= 16) {
                        val dataSize = le32(bytes, offset + 8)
                        val ident = le32(bytes, offset + 12)
                        if (ident == 0x2B464D45 && dataSize >= 4 && 12L + dataSize <= recSize) {
                            val payloadLen = dataSize - 4
                            if (emfPlusStream.size().toLong() + payloadLen <= MAX_ZIP_ENTRY_BYTES) {
                                emfPlusStream.write(bytes, offset + 16, payloadLen)
                            }
                        }
                    }
                }
                81 -> { // EMR_STRETCHDIBITS
                    if (dibFallback == null && recSize >= 80) {
                        dibFallback = decodeEmfDib(bytes, offset, recSize, 48, 52, 56, 60)
                    }
                }
                76, 77 -> { // EMR_BITBLT / EMR_STRETCHBLT
                    if (dibFallback == null && recSize >= 100) {
                        dibFallback = decodeEmfDib(bytes, offset, recSize, 84, 88, 92, 96)
                    }
                }
                14 -> break // EMR_EOF
            }
            offset += recSize
        }

        if (emfPlusStream.size() > 0) {
            extractBitmapFromEmfPlus(emfPlusStream.toByteArray())?.let { bmp ->
                dibFallback?.let { if (!it.isRecycled) it.recycle() }
                return bmp
            }
        }
        dibFallback
    }.getOrNull()

    private fun extractBitmapFromEmfPlus(emfPlus: ByteArray): Bitmap? {
        val continuedObjects = HashMap<Int, Pair<Int, ByteArrayOutputStream>>()
        var pos = 0
        while (pos + 12 <= emfPlus.size) {
            val recType = le16(emfPlus, pos)
            val recFlags = le16(emfPlus, pos + 2)
            val recSize = le32(emfPlus, pos + 4)
            val dataSize = le32(emfPlus, pos + 8)
            if (recSize < 12 || dataSize < 0 || 12L + dataSize > recSize || pos.toLong() + recSize > emfPlus.size) {
                break
            }
            val dataStart = pos + 12
            if (recType == 0x4008) { // EmfPlusObject
                val objId = recFlags and 0xFF
                val objType = (recFlags ushr 8) and 0x7F
                val continued = (recFlags and 0x8000) != 0
                if (objType == 5) { // ObjectTypeImage
                    if (continued) {
                        val existing = continuedObjects[objId]
                        if (existing == null) {
                            if (dataSize >= 4) {
                                val totalSize = le32(emfPlus, dataStart)
                                if (totalSize in 1..MAX_ZIP_ENTRY_BYTES) {
                                    val buf = ByteArrayOutputStream()
                                    buf.write(emfPlus, dataStart + 4, dataSize - 4)
                                    continuedObjects[objId] = totalSize to buf
                                }
                            }
                        } else {
                            val (totalSize, buf) = existing
                            val skipHeader = if (dataSize >= 4 && le32(emfPlus, dataStart) == totalSize) 4 else 0
                            val chunkLen = dataSize - skipHeader
                            if (chunkLen > 0 && buf.size().toLong() + chunkLen <= MAX_ZIP_ENTRY_BYTES) {
                                buf.write(emfPlus, dataStart + skipHeader, chunkLen)
                                if (buf.size() >= totalSize) {
                                    continuedObjects.remove(objId)
                                    decodeEmfPlusImageObject(buf.toByteArray())?.let { return it }
                                }
                            } else if (buf.size().toLong() + chunkLen > MAX_ZIP_ENTRY_BYTES) {
                                continuedObjects.remove(objId)
                            }
                        }
                    } else {
                        val existing = continuedObjects.remove(objId)
                        val objBytes = if (existing != null) {
                            val (_, buf) = existing
                            if (buf.size().toLong() + dataSize <= MAX_ZIP_ENTRY_BYTES) {
                                buf.write(emfPlus, dataStart, dataSize)
                                buf.toByteArray()
                            } else {
                                null
                            }
                        } else {
                            emfPlus.copyOfRange(dataStart, dataStart + dataSize)
                        }
                        if (objBytes != null) {
                            decodeEmfPlusImageObject(objBytes)?.let { return it }
                        }
                    }
                }
            }
            pos += recSize
        }
        return null
    }

    private fun decodeEmfPlusImageObject(obj: ByteArray): Bitmap? {
        if (obj.size <= 28) return null
        val imageDataType = le32(obj, 4)
        if (imageDataType != 1) return null // ImageDataTypeBitmap
        val bitmapDataType = le32(obj, 24)
        if (bitmapDataType != 2) return null // BitmapDataTypeCompressed (PNG/JPEG/GIF/BMP)
        val raw = obj.copyOfRange(28, obj.size)
        return decodeNativeBitmap(raw)
    }

    private fun decodeEmfDib(
        bytes: ByteArray,
        recOffset: Int,
        recSize: Int,
        offBmiPos: Int,
        cbBmiPos: Int,
        offBitsPos: Int,
        cbBitsPos: Int
    ): Bitmap? {
        val offBmi = le32(bytes, recOffset + offBmiPos)
        val cbBmi = le32(bytes, recOffset + cbBmiPos)
        val offBits = le32(bytes, recOffset + offBitsPos)
        val cbBits = le32(bytes, recOffset + cbBitsPos)
        if (cbBmi < 40 || cbBits <= 0) return null
        if (cbBmi.toLong() + cbBits.toLong() > MAX_ZIP_ENTRY_BYTES) return null
        if (offBmi < 0 || offBmi.toLong() + cbBmi > recSize) return null
        if (offBits < 0 || offBits.toLong() + cbBits > recSize) return null
        val bmp = ByteArray(14 + cbBmi + cbBits)
        bmp[0] = 'B'.code.toByte()
        bmp[1] = 'M'.code.toByte()
        writeLe32(bmp, 2, bmp.size)
        writeLe32(bmp, 10, 14 + cbBmi)
        System.arraycopy(bytes, recOffset + offBmi, bmp, 14, cbBmi)
        System.arraycopy(bytes, recOffset + offBits, bmp, 14 + cbBmi, cbBits)
        return decodeNativeBitmap(bmp)
    }

    /** 尝试从 WMF 包装的 DIB 记录（META_STRETCHDIB / META_DIBSTRETCHBLT / META_DIBBITBLT）中恢复光栅图。 */
    private fun extractRasterFromWmf(bytes: ByteArray): Bitmap? = runCatching {
        if (bytes.size < 24) return null
        var offset = if (le32(bytes, 0) == 0x9AC6CDD7.toInt()) 22 else 0
        if (offset + 18 > bytes.size) return null
        val type = le16(bytes, offset)
        val headerSizeWords = le16(bytes, offset + 2)
        if ((type != 1 && type != 2) || headerSizeWords != 9) return null
        offset += 18

        while (offset + 6 <= bytes.size) {
            val sizeWords = le32(bytes, offset)
            val func = le16(bytes, offset + 4)
            if (func == 0) break // META_EOF
            val recBytesLong = sizeWords.toLong() * 2L
            if (recBytesLong < 6L || offset.toLong() + recBytesLong > bytes.size) break
            val recBytes = recBytesLong.toInt()
            val dibRelOffset = when (func) {
                0x0F43 -> 28 // META_STRETCHDIB
                0x0B41 -> 26 // META_DIBSTRETCHBLT
                0x0940 -> 22 // META_DIBBITBLT
                else -> -1
            }
            if (dibRelOffset > 0 && recBytes > dibRelOffset + 40) {
                decodePackedDib(bytes, offset + dibRelOffset, recBytes - dibRelOffset)?.let { return it }
            }
            offset += recBytes
        }
        null
    }.getOrNull()

    private fun decodePackedDib(bytes: ByteArray, dibOffset: Int, dibLength: Int): Bitmap? {
        if (dibLength < 40 || dibLength > MAX_ZIP_ENTRY_BYTES) return null
        val biSize = le32(bytes, dibOffset)
        if (biSize < 40 || biSize > dibLength) return null
        val biBitCount = le16(bytes, dibOffset + 14)
        val biCompression = le32(bytes, dibOffset + 16)
        val biClrUsed = le32(bytes, dibOffset + 32)
        val colorEntries = when {
            biClrUsed > 0 -> biClrUsed
            biBitCount in 1..8 -> 1 shl biBitCount
            else -> 0
        }
        val maskBytes = if (biSize == 40 && biCompression == 3) 12 else 0
        val headerTotal = biSize.toLong() + colorEntries.toLong() * 4L + maskBytes
        if (headerTotal < 40 || headerTotal >= dibLength) return null
        val bmp = ByteArray(14 + dibLength)
        bmp[0] = 'B'.code.toByte()
        bmp[1] = 'M'.code.toByte()
        writeLe32(bmp, 2, bmp.size)
        writeLe32(bmp, 10, (14L + headerTotal).toInt())
        System.arraycopy(bytes, dibOffset, bmp, 14, dibLength)
        return decodeNativeBitmap(bmp)
    }

    private fun le16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun le32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun writeLe32(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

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
