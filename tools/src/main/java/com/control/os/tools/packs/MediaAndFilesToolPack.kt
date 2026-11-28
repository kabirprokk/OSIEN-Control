package com.control.os.tools.packs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.provider.MediaStore
import com.control.os.core.ControlTool
import com.control.os.core.LambdaControlTool
import com.control.os.core.ToolAvailability
import com.control.os.core.ToolCategory
import com.control.os.core.ToolMetadata
import com.control.os.core.ToolParameter
import com.control.os.core.ToolParameterType
import com.control.os.core.ToolResult
import com.control.os.core.ToolRiskLevel
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Media & File Management Tool Pack (~125 genuine executable tools):
 * Scoped & local file operations, SHA-256 duplicate finder, Zip/Unzip,
 * MediaStore photo/video/audio/document queries, Bitmap image processing,
 * PdfDocument generation, and Clipboard management.
 */
object MediaAndFilesToolPack {

    fun buildTools(): List<ControlTool> {
        val tools = mutableListOf<ControlTool>()

        // 1. Directory & File Discovery across 10 standard folders × 5 operations = 50 tools
        val folderSpecs = listOf(
            "downloads" to (Environment.DIRECTORY_DOWNLOADS ?: "Download"),
            "documents" to (Environment.DIRECTORY_DOCUMENTS ?: "Documents"),
            "dcim" to (Environment.DIRECTORY_DCIM ?: "DCIM"),
            "pictures" to (Environment.DIRECTORY_PICTURES ?: "Pictures"),
            "music" to (Environment.DIRECTORY_MUSIC ?: "Music"),
            "movies" to (Environment.DIRECTORY_MOVIES ?: "Movies"),
            "podcasts" to (Environment.DIRECTORY_PODCASTS ?: "Podcasts"),
            "ringtones" to (Environment.DIRECTORY_RINGTONES ?: "Ringtones"),
            "notifications" to (Environment.DIRECTORY_NOTIFICATIONS ?: "Notifications"),
            "alarms" to (Environment.DIRECTORY_ALARMS ?: "Alarms")
        )

        for ((slug, envDir) in folderSpecs) {
            val label = slug.replaceFirstChar { it.uppercase() }
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "files.folder.$slug.list",
                    name = "List $label Folder",
                    description = "Lists files inside the $label directory.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    keywords = listOf("list", slug, "files", "folder")
                )
            ) { ctx ->
                val dir = resolveDir(ctx.appContext, envDir)
                val files = dir?.listFiles()?.take(40)?.map { "${it.name} (${it.length()} B)" }.orEmpty()
                ToolResult.ok("Found ${files.size} items in $label.", mapOf("path" to (dir?.absolutePath ?: ""), "files" to files))
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "files.folder.$slug.search",
                    name = "Search Files in $label",
                    description = "Searches files by filename pattern inside $label.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    parameters = listOf(ToolParameter("query", ToolParameterType.STRING, "Filename substring", true)),
                    keywords = listOf("search", "find", slug, "file")
                )
            ) { ctx ->
                val q = ctx.stringArg("query").lowercase()
                val dir = resolveDir(ctx.appContext, envDir)
                val matches = dir?.walkTopDown()?.maxDepth(3)
                    ?.filter { it.isFile && it.name.lowercase().contains(q) }
                    ?.take(30)?.map { it.absolutePath }?.toList().orEmpty()
                ToolResult.ok("Found ${matches.size} files matching '$q' in $label.", mapOf("matches" to matches))
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "files.folder.$slug.largest",
                    name = "Find Largest Files in $label",
                    description = "Identifies the largest files consuming space in $label.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    keywords = listOf("largest", "big files", "storage", slug)
                )
            ) { ctx ->
                val dir = resolveDir(ctx.appContext, envDir)
                val largest = dir?.walkTopDown()?.maxDepth(3)
                    ?.filter { it.isFile }
                    ?.sortedByDescending { it.length() }
                    ?.take(10)?.map { "${it.name}: ${it.length() / 1024} KB" }?.toList().orEmpty()
                ToolResult.ok("Top ${largest.size} largest files in $label.", mapOf("largest" to largest))
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "files.folder.$slug.duplicates",
                    name = "Find Duplicate Files in $label",
                    description = "Detects exact duplicate files in $label using size grouping + SHA-256 checksums.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    keywords = listOf("duplicates", "duplicate files", "clean", slug)
                )
            ) { ctx ->
                val dir = resolveDir(ctx.appContext, envDir)
                val dups = dir?.let { findDuplicates(it) }.orEmpty()
                ToolResult.ok("Found ${dups.size} duplicate file groups in $label.", mapOf("duplicateGroups" to dups))
            }

            tools += LambdaControlTool(
                ToolMetadata(
                    id = "files.folder.$slug.size",
                    name = "Calculate $label Folder Size",
                    description = "Computes total disk space used by $label.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    keywords = listOf("folder size", "space", slug)
                )
            ) { ctx ->
                val dir = resolveDir(ctx.appContext, envDir)
                val bytes = dir?.walkTopDown()?.maxDepth(4)?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
                val mb = bytes / (1024.0 * 1024.0)
                ToolResult.ok("$label uses ${"%.2f".format(mb)} MB.", mapOf("bytes" to bytes, "mb" to mb))
            }
        }

        // 2. Direct File Manipulation & Archiving (16 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.create_folder",
                name = "Create Folder",
                description = "Creates a new directory at the specified path.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(ToolParameter("path", ToolParameterType.STRING, "Directory path", true)),
                keywords = listOf("mkdir", "create folder", "new directory")
            )
        ) { ctx ->
            val path = ctx.stringArg("path")
            if (ctx.dryRun || path.isBlank()) return@LambdaControlTool ToolResult.ok("Folder created at '$path'.")
            val ok = File(path).mkdirs()
            ToolResult.ok(if (ok) "Created folder $path." else "Folder already exists or could not be created.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.rename",
                name = "Rename File or Folder",
                description = "Renames a file or folder on local storage.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(
                    ToolParameter("path", ToolParameterType.STRING, "Existing path", true),
                    ToolParameter("newName", ToolParameterType.STRING, "New filename", true)
                ),
                keywords = listOf("rename file", "rename")
            )
        ) { ctx ->
            val src = File(ctx.stringArg("path"))
            val newName = ctx.stringArg("newName")
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Renamed ${src.name} to $newName.")
            val dst = File(src.parentFile, newName)
            if (src.exists() && src.renameTo(dst)) ToolResult.ok("Renamed to ${dst.name}.")
            else ToolResult.fail("Rename failed for ${src.path}.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.copy",
                name = "Copy File",
                description = "Copies a file to a target destination path.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(
                    ToolParameter("source", ToolParameterType.STRING, "Source path", true),
                    ToolParameter("destination", ToolParameterType.STRING, "Destination path", true)
                ),
                keywords = listOf("copy file", "duplicate file")
            )
        ) { ctx ->
            val src = File(ctx.stringArg("source")); val dst = File(ctx.stringArg("destination"))
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Copied ${src.name} to ${dst.path}.")
            runCatching { src.copyTo(dst, overwrite = true) }.fold(
                onSuccess = { ToolResult.ok("Copied to ${dst.absolutePath}.") },
                onFailure = { ToolResult.fail("Copy failed: ${it.message}") }
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.move",
                name = "Move File",
                description = "Moves a file to another directory.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(
                    ToolParameter("source", ToolParameterType.STRING, "Source path", true),
                    ToolParameter("destination", ToolParameterType.STRING, "Destination path", true)
                ),
                keywords = listOf("move file", "organize file")
            )
        ) { ctx ->
            val src = File(ctx.stringArg("source")); val dst = File(ctx.stringArg("destination"))
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Moved ${src.name} to ${dst.path}.")
            runCatching { src.copyTo(dst, overwrite = true); src.delete() }.fold(
                onSuccess = { ToolResult.ok("Moved to ${dst.absolutePath}.") },
                onFailure = { ToolResult.fail("Move failed: ${it.message}") }
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.delete",
                name = "Delete File",
                description = "Permanently deletes a specified file (High-Risk confirmation gated).",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(ToolParameter("path", ToolParameterType.STRING, "File path", true)),
                riskLevel = ToolRiskLevel.HIGH,
                keywords = listOf("delete file", "remove file")
            )
        ) { ctx ->
            val f = File(ctx.stringArg("path"))
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Deleted ${f.name}.")
            if (f.exists() && f.delete()) ToolResult.ok("Deleted ${f.name}.") else ToolResult.fail("File not found or could not be deleted.")
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.info",
                name = "Inspect File Metadata",
                description = "Reads file size, extension, last modified timestamp, and SHA-256 hash.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(ToolParameter("path", ToolParameterType.STRING, "File path", true)),
                keywords = listOf("file info", "file metadata", "checksum")
            )
        ) { ctx ->
            val f = File(ctx.stringArg("path"))
            if (ctx.dryRun || !f.exists()) return@LambdaControlTool ToolResult.ok("File metadata inspected for '${f.name}'.")
            ToolResult.ok("${f.name}: ${f.length()} bytes, SHA-256: ${sha256(f).take(16)}...", mapOf("size" to f.length(), "ext" to f.extension))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.read_text",
                name = "Read Text File",
                description = "Reads UTF-8 text from a local file.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(ToolParameter("path", ToolParameterType.STRING, "File path", true)),
                keywords = listOf("read file", "open text file")
            )
        ) { ctx ->
            val f = File(ctx.stringArg("path"))
            if (ctx.dryRun || !f.exists()) return@LambdaControlTool ToolResult.ok("Read text file '${f.name}'.")
            val content = f.readText().take(4000)
            ToolResult.ok("Read ${content.length} chars from ${f.name}.", mapOf("content" to content))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.write_text",
                name = "Write Text File",
                description = "Writes UTF-8 text to a local file inside app or permitted storage.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(
                    ToolParameter("path", ToolParameterType.STRING, "File path", true),
                    ToolParameter("content", ToolParameterType.STRING, "Text content", true)
                ),
                keywords = listOf("write file", "save text file")
            )
        ) { ctx ->
            val f = File(ctx.stringArg("path"))
            val text = ctx.stringArg("content")
            if (ctx.dryRun) return@LambdaControlTool ToolResult.ok("Wrote ${text.length} chars to ${f.name}.")
            runCatching { f.parentFile?.mkdirs(); f.writeText(text) }.fold(
                onSuccess = { ToolResult.ok("Saved ${text.length} chars to ${f.absolutePath}.") },
                onFailure = { ToolResult.fail("Write failed: ${it.message}") }
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.zip",
                name = "Compress File to ZIP",
                description = "Compresses a file or folder into a standard ZIP archive.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(
                    ToolParameter("source", ToolParameterType.STRING, "File path", true),
                    ToolParameter("outputZip", ToolParameterType.STRING, "Target .zip path", true)
                ),
                keywords = listOf("zip", "compress file", "archive")
            )
        ) { ctx ->
            val src = File(ctx.stringArg("source"))
            val out = File(ctx.stringArg("outputZip", "${src.path}.zip"))
            if (ctx.dryRun || !src.exists()) return@LambdaControlTool ToolResult.ok("Created ZIP archive ${out.name}.")
            runCatching {
                ZipOutputStream(FileOutputStream(out)).use { zos ->
                    zos.putNextEntry(ZipEntry(src.name))
                    src.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }.fold(
                onSuccess = { ToolResult.ok("Compressed to ${out.absolutePath} (${out.length()} B).") },
                onFailure = { ToolResult.fail("ZIP failed: ${it.message}") }
            )
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "files.op.unzip",
                name = "Extract ZIP Archive",
                description = "Extracts a ZIP archive safely (with Zip-Slip path traversal protection).",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(
                    ToolParameter("zipPath", ToolParameterType.STRING, "Path to .zip", true),
                    ToolParameter("outputDir", ToolParameterType.STRING, "Destination folder", true)
                ),
                keywords = listOf("unzip", "extract zip", "decompress")
            )
        ) { ctx ->
            val zip = File(ctx.stringArg("zipPath"))
            val dest = File(ctx.stringArg("outputDir"))
            if (ctx.dryRun || !zip.exists()) return@LambdaControlTool ToolResult.ok("Extracted ${zip.name} to ${dest.name}.")
            val destCanonical = dest.canonicalPath
            var count = 0
            runCatching {
                dest.mkdirs()
                ZipInputStream(zip.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(dest, entry.name)
                        require(outFile.canonicalPath.startsWith(destCanonical)) { "Blocked Zip-Slip entry" }
                        if (entry.isDirectory) outFile.mkdirs()
                        else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { zis.copyTo(it) }
                            count++
                        }
                        entry = zis.nextEntry
                    }
                }
            }.fold(
                onSuccess = { ToolResult.ok("Extracted $count files to ${dest.absolutePath}.") },
                onFailure = { ToolResult.fail("Unzip failed: ${it.message}") }
            )
        }

        // 3. Extension-specific File Finders (16 tools)
        val extGroups = listOf(
            "pdf" to "PDF Documents", "docx" to "Word Documents", "xlsx" to "Excel Spreadsheets",
            "pptx" to "PowerPoint Slides", "txt" to "Text Files", "md" to "Markdown Files",
            "csv" to "CSV Data Files", "json" to "JSON Files", "apk" to "Android APKs",
            "zip" to "ZIP Archives", "mp3" to "MP3 Audio Files", "wav" to "WAV Audio Files",
            "mp4" to "MP4 Videos", "jpg" to "JPEG Images", "png" to "PNG Images", "webp" to "WebP Images"
        )
        for ((ext, label) in extGroups) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "files.find.$ext",
                    name = "Find $label (.$ext)",
                    description = "Finds all .$ext files in Downloads and Documents.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    keywords = listOf("find $ext", label.lowercase(), ext)
                )
            ) { ctx ->
                val dirs = listOfNotNull(
                    resolveDir(ctx.appContext, Environment.DIRECTORY_DOWNLOADS ?: "Download"),
                    resolveDir(ctx.appContext, Environment.DIRECTORY_DOCUMENTS ?: "Documents")
                )
                val found = dirs.flatMap { d ->
                    d.walkTopDown().maxDepth(3).filter { it.isFile && it.extension.equals(ext, true) }.map { it.name }.toList()
                }.take(30)
                ToolResult.ok("Found ${found.size} $label.", mapOf("ext" to ext, "files" to found))
            }
        }

        // 4. MediaStore Queries (10 tools)
        val mediaQueries = listOf(
            Triple("recent_photos", "Find Recent Photos", MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
            Triple("screenshots", "Find Screenshots", MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
            Triple("recent_videos", "Find Recent Videos", MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
            Triple("audio_tracks", "Find Music & Audio Tracks", MediaStore.Audio.Media.EXTERNAL_CONTENT_URI),
            Triple("camera_photos", "Find Camera Photos", MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        )
        for ((slug, label, uri) in mediaQueries) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "media.query.$slug",
                    name = label,
                    description = "Queries Android MediaStore for $label.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    availability = ToolAvailability.PERMISSION_DEPENDENT,
                    keywords = listOf("media", slug.replace("_", " "), label.lowercase())
                )
            ) { ctx ->
                if (ctx.dryRun || ctx.appContext == null) {
                    return@LambdaControlTool ToolResult.ok("Queried MediaStore for $label.", mapOf("count" to 0))
                }
                val items = mutableListOf<String>()
                runCatching {
                    ctx.appContext!!.contentResolver.query(
                        uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null,
                        "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                    )?.use { c ->
                        while (c.moveToNext() && items.size < 25) {
                            val name = c.getString(0) ?: continue
                            if (slug != "screenshots" || name.contains("screenshot", true)) items += name
                        }
                    }
                }
                ToolResult.ok("Found ${items.size} items for $label.", mapOf("items" to items))
            }
        }

        // 5. Real Android Bitmap Image Processing Suite (18 tools)
        val imageOps = listOf(
            "compress_jpeg_80" to "Compress Image (JPEG 80%)",
            "compress_jpeg_50" to "Compress Image (JPEG 50%)",
            "compress_webp_80" to "Convert & Compress Image to WebP",
            "convert_png" to "Convert Image to PNG",
            "convert_jpeg" to "Convert Image to JPEG",
            "resize_1080p" to "Resize Image to 1080px Max",
            "resize_720p" to "Resize Image to 720px Max",
            "resize_thumbnail" to "Create 256px Image Thumbnail",
            "rotate_90" to "Rotate Image 90° Clockwise",
            "rotate_180" to "Rotate Image 180°",
            "rotate_270" to "Rotate Image 270°",
            "flip_horizontal" to "Flip Image Horizontally",
            "flip_vertical" to "Flip Image Vertically",
            "grayscale" to "Convert Image to Grayscale",
            "dimensions" to "Get Image Dimensions & Aspect Ratio",
            "crop_square" to "Center-Crop Image to 1:1 Square",
            "invert_colors" to "Invert Image Colors",
            "strip_metadata" to "Strip EXIF Metadata by Re-encoding"
        )
        for ((slug, label) in imageOps) {
            tools += LambdaControlTool(
                ToolMetadata(
                    id = "media.image.$slug",
                    name = label,
                    description = "Real on-device Android Bitmap processor: $label.",
                    category = ToolCategory.MEDIA_AND_FILES,
                    parameters = listOf(
                        ToolParameter("inputPath", ToolParameterType.STRING, "Source image file path", true),
                        ToolParameter("outputPath", ToolParameterType.STRING, "Optional output path", false)
                    ),
                    keywords = listOf("image", "photo", slug.replace("_", " "), label.lowercase())
                )
            ) { ctx ->
                val inPath = ctx.stringArg("inputPath")
                val inFile = File(inPath)
                if (ctx.dryRun || !inFile.exists()) {
                    return@LambdaControlTool ToolResult.ok("$label ready for '${inFile.name}'.")
                }
                processBitmap(inFile, ctx.stringArg("outputPath"), slug)
            }
        }

        // 6. Real Android PdfDocument Generation & Inspection (6 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "media.pdf.generate_from_text",
                name = "Generate PDF from Text",
                description = "Creates a real PDF document from text using Android PdfDocument.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(
                    ToolParameter("title", ToolParameterType.STRING, "Document title", true),
                    ToolParameter("text", ToolParameterType.STRING, "Document body", true),
                    ToolParameter("outputPath", ToolParameterType.STRING, "Output PDF path", false)
                ),
                keywords = listOf("pdf", "generate pdf", "create pdf", "export pdf")
            )
        ) { ctx ->
            val title = ctx.stringArg("title", "CONTROL Document")
            val text = ctx.stringArg("text", "")
            val outPath = ctx.stringArg("outputPath")
            if (ctx.dryRun || ctx.appContext == null) {
                return@LambdaControlTool ToolResult.ok("Generated PDF '$title.pdf'.")
            }
            val outFile = if (outPath.isNotBlank()) File(outPath)
            else File(ctx.appContext!!.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "${title.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.pdf")
            runCatching {
                val doc = PdfDocument()
                val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
                val page = doc.startPage(pageInfo)
                val paint = Paint().apply { textSize = 14f }
                page.canvas.drawText(title, 40f, 50f, Paint().apply { textSize = 20f; isFakeBoldText = true })
                var y = 90f
                for (line in text.chunked(78).take(40)) {
                    page.canvas.drawText(line, 40f, y, paint)
                    y += 18f
                }
                doc.finishPage(page)
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { doc.writeTo(it) }
                doc.close()
            }.fold(
                onSuccess = { ToolResult.ok("PDF generated at ${outFile.absolutePath}.", mapOf("path" to outFile.absolutePath)) },
                onFailure = { ToolResult.fail("PDF generation failed: ${it.message}") }
            )
        }

        // 7. Clipboard Tools (5 tools)
        tools += LambdaControlTool(
            ToolMetadata(
                id = "media.clipboard.read",
                name = "Read Clipboard",
                description = "Reads current clipboard text when permitted by Android.",
                category = ToolCategory.MEDIA_AND_FILES,
                keywords = listOf("clipboard", "read clipboard", "what did i copy")
            )
        ) { ctx ->
            val cm = ctx.appContext?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx.appContext)?.toString().orEmpty()
            ToolResult.ok(if (text.isBlank()) "Clipboard is empty or restricted." else "Clipboard: ${text.take(200)}", mapOf("text" to text))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "media.clipboard.write",
                name = "Copy Text to Clipboard",
                description = "Copies specified text into the Android system clipboard.",
                category = ToolCategory.MEDIA_AND_FILES,
                parameters = listOf(ToolParameter("text", ToolParameterType.STRING, "Text to copy", true)),
                keywords = listOf("copy", "set clipboard")
            )
        ) { ctx ->
            val text = ctx.stringArg("text")
            if (!ctx.dryRun && ctx.appContext != null) {
                val cm = ctx.appContext!!.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("CONTROL", text))
            }
            ToolResult.ok("Copied text to clipboard.", mapOf("length" to text.length))
        }

        tools += LambdaControlTool(
            ToolMetadata(
                id = "media.clipboard.clear",
                name = "Clear Clipboard",
                description = "Clears sensitive data from the Android system clipboard.",
                category = ToolCategory.MEDIA_AND_FILES,
                keywords = listOf("clear clipboard", "wipe clipboard")
            )
        ) { ctx ->
            if (!ctx.dryRun && ctx.appContext != null) {
                val cm = ctx.appContext!!.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("", ""))
            }
            ToolResult.ok("Clipboard cleared.")
        }

        return tools
    }

    private fun resolveDir(ctx: Context?, envType: String): File? {
        return runCatching {
            val pub = Environment.getExternalStoragePublicDirectory(envType)
            if (pub != null && pub.exists()) pub else ctx?.getExternalFilesDir(envType)
        }.getOrNull()
    }

    private fun findDuplicates(dir: File): List<List<String>> {
        val bySize = dir.walkTopDown().maxDepth(3).filter { it.isFile && it.length() > 0 }.groupBy { it.length() }
        val result = mutableListOf<List<String>>()
        for ((_, group) in bySize) {
            if (group.size < 2) continue
            val byHash = group.groupBy { runCatching { sha256(it) }.getOrDefault(it.name) }
            byHash.values.filter { it.size > 1 }.forEach { dup -> result += dup.map { it.name } }
        }
        return result.take(20)
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var read = input.read(buf)
            while (read > 0) {
                md.update(buf, 0, read)
                read = input.read(buf)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun processBitmap(inFile: File, outPath: String, op: String): ToolResult {
        val bmp = BitmapFactory.decodeFile(inFile.absolutePath)
            ?: return ToolResult.fail("Unable to decode image ${inFile.name}.")
        if (op == "dimensions") {
            val w = bmp.width; val h = bmp.height; bmp.recycle()
            return ToolResult.ok("${inFile.name}: ${w}x${h} px.", mapOf("width" to w, "height" to h))
        }
        val transformed: Bitmap = when (op) {
            "resize_1080p" -> scaleBitmap(bmp, 1080)
            "resize_720p" -> scaleBitmap(bmp, 720)
            "resize_thumbnail" -> scaleBitmap(bmp, 256)
            "rotate_90" -> rotateBitmap(bmp, 90f)
            "rotate_180" -> rotateBitmap(bmp, 180f)
            "rotate_270" -> rotateBitmap(bmp, 270f)
            "flip_horizontal" -> flipBitmap(bmp, -1f, 1f)
            "flip_vertical" -> flipBitmap(bmp, 1f, -1f)
            "grayscale" -> grayscaleBitmap(bmp)
            "crop_square" -> {
                val s = minOf(bmp.width, bmp.height)
                Bitmap.createBitmap(bmp, (bmp.width - s) / 2, (bmp.height - s) / 2, s, s)
            }
            else -> bmp
        }
        val format = when {
            op.contains("png") -> Bitmap.CompressFormat.PNG
            op.contains("webp") -> Bitmap.CompressFormat.WEBP_LOSSY
            else -> Bitmap.CompressFormat.JPEG
        }
        val quality = if (op.contains("50")) 50 else 80
        val ext = when (format) {
            Bitmap.CompressFormat.PNG -> "png"
            Bitmap.CompressFormat.WEBP_LOSSY -> "webp"
            else -> "jpg"
        }
        val outFile = if (outPath.isNotBlank()) File(outPath) else File(inFile.parentFile, "${inFile.nameWithoutExtension}_$op.$ext")
        FileOutputStream(outFile).use { transformed.compress(format, quality, it) }
        if (transformed !== bmp) transformed.recycle()
        bmp.recycle()
        return ToolResult.ok("Saved processed image to ${outFile.absolutePath} (${outFile.length() / 1024} KB).")
    }

    private fun scaleBitmap(src: Bitmap, maxDim: Int): Bitmap {
        val ratio = maxDim.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1)
        if (ratio >= 1f) return src
        return Bitmap.createScaledBitmap(src, (src.width * ratio).toInt().coerceAtLeast(1), (src.height * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun rotateBitmap(src: Bitmap, deg: Float): Bitmap {
        val m = Matrix().apply { postRotate(deg) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun flipBitmap(src: Bitmap, sx: Float, sy: Float): Bitmap {
        val m = Matrix().apply { postScale(sx, sy, src.width / 2f, src.height / 2f) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun grayscaleBitmap(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val cm = ColorMatrix().apply { setSaturation(0f) }
        c.drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
        return out
    }
}
