package br.com.viblio.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.*
import br.com.centralcasa.books.*
import br.com.centralcasa.data.LocalSettings
import br.com.centralcasa.ui.DisplayUi
import br.com.viblio.share.*
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Interactive read-only shelf exporter in Account allowing any user to save or share
 * their shelf as Standing Spines (PNG), Covers Grid (PNG), CSV, or portable JSON.
 */
class ShelfExportDialog(
    private val activity: Activity,
    private val ui: DisplayUi,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var previewView: ImageView? = null
    private var currentBitmap: Bitmap? = null
    private var renderEpoch = 0
    @Volatile private var closed = false

    fun close() {
        renderEpoch++
        previewView?.setImageDrawable(null)
        previewView = null
        dialog?.dismiss()
        dialog = null
        currentBitmap = null
    }

    fun destroy() {
        closed = true
        close()
        mainHandler.removeCallbacksAndMessages(null)
        worker.shutdown()
    }

    private fun uiAlive(): Boolean = !closed && !activity.isFinishing && !activity.isDestroyed

    private fun loadManualOrder(settings: LocalSettings, kind: String): List<String> {
        fun parse(key: String): List<String> = runCatching {
            val raw = settings.get(key)
            if (raw.isBlank()) emptyList()
            else JSONArray(raw).let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) } }
        }.getOrDefault(emptyList())

        return if (kind == "all") {
            parse("SHELF_MANUAL_ORDER:all").ifEmpty {
                listOf("book", "manga", "comic").flatMap { parse("SHELF_MANUAL_ORDER:$it") }.distinct()
            }
        } else {
            parse("SHELF_MANUAL_ORDER:$kind").ifEmpty { parse("SHELF_MANUAL_ORDER:all") }
        }
    }

    fun show() {
        if (!uiAlive()) return
        close()

        var exportFormat = ShelfExportFormat.SPINES
        var kindFilter = "all"
        var formatFilter: String? = null
        var busyIo = false

        val settings = LocalSettings(activity)
        val body = ui.column().apply { setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10)) }

        fun chip(label: String): TextView = TextView(activity).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            isFocusable = true
        }

        fun styleChip(btn: TextView, active: Boolean) {
            btn.setTextColor(if (active) ui.background else ui.text)
            btn.background = if (active) ui.pillShape(ui.accent, 14) else ui.pillShape(ui.activeSurface, 14, ui.lineColor)
        }

        // Row 1: Format (Lombadas | Capas | CSV | JSON)
        val fmtScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val fmtRow = ui.row()
        fmtScroll.addView(fmtRow)
        body.addView(fmtScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) })
        val fmtBtns = linkedMapOf<ShelfExportFormat, TextView>()
        ShelfExportFormat.entries.forEachIndexed { idx, f ->
            val b = chip(f.label).apply { tag = "shelf-export-format:${f.name.lowercase(Locale.US)}" }
            fmtBtns[f] = b
            fmtRow.addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = ui.dp(6) })
        }

        // Row 2: Kind filter (Todos | Livros | Mangás | Quadrinhos)
        val kindScroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
        val kindRow = ui.row()
        kindScroll.addView(kindRow)
        body.addView(kindScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(6) })
        val kindOptions = listOf("all" to "Todos", "book" to "Livros", "manga" to "Mangás", "comic" to "Quadrinhos")
        val kindBtns = linkedMapOf<String, TextView>()
        kindOptions.forEachIndexed { idx, (k, label) ->
            val b = chip(label).apply { textSize = 10.5f }
            kindBtns[k] = b
            kindRow.addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = ui.dp(6) })
        }

        // Row 3: Media format filter (Todos | Só físicos | Só e-books)
        val mediaRow = ui.row()
        body.addView(mediaRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(10) })
        val mediaOptions = listOf<Pair<String?, String>>(null to "Físico + E-book", "physical" to "Só físicos", "ebook" to "Só e-books")
        val mediaBtns = linkedMapOf<String?, TextView>()
        mediaOptions.forEachIndexed { idx, (key, label) ->
            val b = chip(label).apply { textSize = 10.5f }
            mediaBtns[key] = b
            mediaRow.addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = ui.dp(6) })
        }

        // Preview / File summary area
        val previewFrame = FrameLayout(activity).apply {
            background = ui.pillShape(ui.activeSurface, 12, ui.lineColor)
        }
        val preview = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        previewView = preview
        val infoCenter = TextView(activity).apply {
            text = "Gerando prévia…"
            textSize = 12f
            setTextColor(ui.muted)
            gravity = Gravity.CENTER
            setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
        }
        previewFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
        previewFrame.addView(infoCenter, FrameLayout.LayoutParams(-1, -1))
        body.addView(previewFrame, LinearLayout.LayoutParams(-1, ui.dp(340)).apply { bottomMargin = ui.dp(6) })

        val statusInfo = TextView(activity).apply {
            textSize = 10.5f
            setTextColor(ui.muted)
            gravity = Gravity.CENTER
        }
        body.addView(statusInfo, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(10) })

        val actions = ui.row()
        body.addView(actions, LinearLayout.LayoutParams(-1, -2))
        lateinit var saveBtn: TextView
        lateinit var shareBtn: TextView

        fun subtitleText(): String {
            val parts = mutableListOf<String>()
            val kindLbl = kindOptions.firstOrNull { it.first == kindFilter }?.second ?: "Todos"
            if (kindFilter != "all") parts.add(kindLbl)
            when (formatFilter) {
                "physical" -> parts.add("Livros físicos")
                "ebook" -> parts.add("E-books")
            }
            return parts.joinToString(" · ")
        }

        fun exportSlug(): String {
            val suffix = listOfNotNull(
                kindFilter.takeIf { it != "all" },
                formatFilter,
                if (exportFormat == ShelfExportFormat.SPINES) "lombadas" else if (exportFormat == ShelfExportFormat.COVERS) "capas" else null,
            ).joinToString("_")
            return if (suffix.isBlank()) "viblio_estante" else "viblio_estante_$suffix"
        }

        fun updateActionState() {
            val ready = !busyIo && (!exportFormat.isImage || currentBitmap != null)
            saveBtn.text = if (exportFormat.isImage) "Salvar imagem" else "Salvar ${exportFormat.label}"
            saveBtn.isEnabled = ready
            shareBtn.isEnabled = ready
            saveBtn.alpha = if (ready) 1f else 0.5f
            shareBtn.alpha = if (ready) 1f else 0.5f
        }

        fun syncStyles() {
            fmtBtns.forEach { (f, b) -> styleChip(b, f == exportFormat) }
            kindBtns.forEach { (k, b) -> styleChip(b, k == kindFilter) }
            mediaBtns.forEach { (m, b) -> styleChip(b, m == formatFilter) }
        }

        fun rerender() {
            syncStyles()
            val epoch = ++renderEpoch
            val fmtSnap = exportFormat
            val kindSnap = kindFilter
            val mediaSnap = formatFilter
            val subSnap = subtitleText()
            val accent = ui.accent
            val appCtx = activity.applicationContext
            val manualOrder = loadManualOrder(settings, kindSnap)

            preview.setImageDrawable(null)
            currentBitmap = null
            infoCenter.visibility = View.VISIBLE
            infoCenter.text = if (fmtSnap.isImage) "Gerando imagem da estante…" else "Preparando arquivo ${fmtSnap.label}…"
            statusInfo.text = ""
            updateActionState()

            worker.execute {
                val repo = LibraryRepository(appCtx)
                val outcome = runCatching {
                    val allBooks = repo.books(true)
                    val allColls = repo.collections(true)
                    if (fmtSnap.isImage) {
                        val tiles = ShelfExporter.resolveShelfTiles(allBooks, allColls, kindSnap, mediaSnap, manualOrder)
                        val bmp = if (fmtSnap == ShelfExportFormat.SPINES) {
                            ShelfExportRenderer.renderSpinesPng(appCtx, tiles, subSnap, accent)
                        } else {
                            ShelfExportRenderer.renderCoversPng(appCtx, tiles, subSnap, accent)
                        }
                        val lbl = if (tiles.size == 1) "1 item" else "${tiles.size} itens"
                        Triple(bmp as Bitmap?, "$lbl · PNG (${bmp.width}×${bmp.height})", "")
                    } else {
                        val filtered = ShelfExporter.filterBooks(allBooks, allColls, kindSnap, mediaSnap)
                        val fileName = ShelfExporter.safeFileName(exportSlug(), fmtSnap.ext)
                        val desc = if (fmtSnap == ShelfExportFormat.CSV) {
                            "$fileName\n\n${filtered.size} ${if (filtered.size == 1) "livro" else "livros"} · planilha UTF-8 com título, autor, formato, status e nota."
                        } else {
                            "$fileName\n\n${filtered.size} ${if (filtered.size == 1) "livro" else "livros"} · JSON portátil da sua estante (sem credenciais)."
                        }
                        Triple(null, "${filtered.size} ${if (filtered.size == 1) "livro" else "livros"} · ${fmtSnap.label}", desc)
                    }
                }
                repo.close()

                mainHandler.post {
                    if (!uiAlive() || epoch != renderEpoch || previewView !== preview) {
                        outcome.getOrNull()?.first?.let { if (!it.isRecycled) it.recycle() }
                        return@post
                    }
                    outcome.fold(
                        onSuccess = { (bmp, status, centerDesc) ->
                            if (bmp != null) {
                                currentBitmap = bmp
                                val maxSide = maxOf(bmp.width, bmp.height)
                                val displayBmp = if (maxSide > 2048) {
                                    val ratio = 2048f / maxSide.toFloat()
                                    val pw = (bmp.width * ratio).toInt().coerceAtLeast(1)
                                    val ph = (bmp.height * ratio).toInt().coerceAtLeast(1)
                                    Bitmap.createScaledBitmap(bmp, pw, ph, true)
                                } else bmp
                                preview.setImageBitmap(displayBmp)
                                infoCenter.visibility = View.GONE
                            } else {
                                infoCenter.visibility = View.VISIBLE
                                infoCenter.text = centerDesc
                            }
                            statusInfo.text = status
                        },
                        onFailure = {
                            infoCenter.visibility = View.VISIBLE
                            infoCenter.text = "Não foi possível preparar a exportação."
                            statusInfo.text = ""
                        },
                    )
                    updateActionState()
                }
            }
        }

        fmtBtns.forEach { (f, b) -> b.setOnClickListener { if (exportFormat != f && !busyIo) { exportFormat = f; rerender() } } }
        kindBtns.forEach { (k, b) -> b.setOnClickListener { if (kindFilter != k && !busyIo) { kindFilter = k; rerender() } } }
        mediaBtns.forEach { (m, b) -> b.setOnClickListener { if (formatFilter != m && !busyIo) { formatFilter = m; rerender() } } }

        saveBtn = ui.action(actions, "Salvar imagem") {
            if (busyIo) return@action
            busyIo = true
            updateActionState()
            val fmtSnap = exportFormat
            val kindSnap = kindFilter
            val mediaSnap = formatFilter
            val bmpSnap = currentBitmap
            val fileName = ShelfExporter.safeFileName(exportSlug(), fmtSnap.ext)
            val appCtx = activity.applicationContext
            worker.execute {
                val res = runCatching {
                    if (fmtSnap.isImage) {
                        val bmp = requireNotNull(bmpSnap) { "Imagem indisponível." }
                        savePng(appCtx, bmp, fileName)
                    } else {
                        val content = buildTextExport(appCtx, fmtSnap, kindSnap, mediaSnap)
                        saveDocument(appCtx, content.toByteArray(Charsets.UTF_8), fmtSnap.mime, fileName)
                    }
                }
                mainHandler.post {
                    busyIo = false
                    if (!uiAlive()) return@post
                    updateActionState()
                    res.fold(
                        onSuccess = { msg -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show() },
                        onFailure = { Toast.makeText(activity, "Não foi possível salvar o arquivo.", Toast.LENGTH_LONG).show() },
                    )
                }
            }
        }.apply {
            minHeight = ui.dp(40); textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(8) }
        }

        shareBtn = ui.action(actions, "Compartilhar", primary = true) {
            if (busyIo) return@action
            busyIo = true
            updateActionState()
            val fmtSnap = exportFormat
            val kindSnap = kindFilter
            val mediaSnap = formatFilter
            val bmpSnap = currentBitmap
            val fileName = ShelfExporter.safeFileName(exportSlug(), fmtSnap.ext)
            val appCtx = activity.applicationContext
            worker.execute {
                val res = runCatching {
                    val dir = ViblioShareProvider.directory(appCtx)
                    val outFile = File(dir, fileName)
                    val tmpFile = File.createTempFile("shelf-", ".tmp", dir)
                    try {
                        if (fmtSnap.isImage) {
                            val bmp = requireNotNull(bmpSnap) { "Imagem indisponível." }
                            FileOutputStream(tmpFile).use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                        } else {
                            val content = buildTextExport(appCtx, fmtSnap, kindSnap, mediaSnap)
                            tmpFile.writeBytes(content.toByteArray(Charsets.UTF_8))
                        }
                        if (!tmpFile.renameTo(outFile)) tmpFile.copyTo(outFile, overwrite = true)
                    } finally {
                        if (tmpFile.exists()) tmpFile.delete()
                    }
                    ViblioShareProvider.pruneOld(appCtx)
                    ViblioShareProvider.uriFor(fileName) to fmtSnap
                }
                mainHandler.post {
                    busyIo = false
                    if (!uiAlive()) return@post
                    updateActionState()
                    res.fold(
                        onSuccess = { (uri, fmt) ->
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = fmt.mime
                                putExtra(Intent.EXTRA_STREAM, uri)
                                clipData = ClipData.newRawUri("Estante Viblio", uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { activity.startActivity(Intent.createChooser(send, "Compartilhar estante")) }
                                .onFailure { Toast.makeText(activity, "Não foi possível compartilhar.", Toast.LENGTH_LONG).show() }
                        },
                        onFailure = { Toast.makeText(activity, "Não foi possível preparar o compartilhamento.", Toast.LENGTH_LONG).show() },
                    )
                }
            }
        }.apply {
            minHeight = ui.dp(40); textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(40), 1f)
        }

        rerender()
        dialog = AlertDialog.Builder(activity)
            .setTitle("Exportar minha estante")
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton("Fechar") { _, _ -> close() }
            .create().also { d ->
                d.setOnDismissListener {
                    closed = true
                    renderEpoch++
                    mainHandler.removeCallbacksAndMessages(null)
                    preview.setImageDrawable(null)
                    if (previewView === preview) previewView = null
                    currentBitmap = null
                    if (dialog === d) dialog = null
                    worker.shutdown()
                }
                d.show()
                d.window?.setBackgroundDrawable(ui.shape(ui.surface, 0))
            }
    }

    private fun buildTextExport(appCtx: Context, format: ShelfExportFormat, kind: String, bookFormat: String?): String {
        val repo = LibraryRepository(appCtx)
        return try {
            val allBooks = repo.books(true)
            val allColls = repo.collections(true)
            val filtered = ShelfExporter.filterBooks(allBooks, allColls, kind, bookFormat)
            if (format == ShelfExportFormat.CSV) {
                ShelfExporter.toCsv(filtered, allColls)
            } else {
                ShelfExporter.toJson(filtered, allColls, repo.sessions(), repo.dates())
            }
        } finally {
            repo.close()
        }
    }

    private fun savePng(appCtx: Context, bmp: Bitmap, fileName: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Viblio")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = appCtx.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore retornou vazio")
            try {
                resolver.openOutputStream(uri)?.use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    ?: throw IllegalStateException("Sem acesso de escrita")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return "Salva em Fotos/Viblio."
        }
        val dir = File(appCtx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: appCtx.filesDir, "Viblio").apply { mkdirs() }
        FileOutputStream(File(dir, fileName)).use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        return "Salva em $fileName."
    }

    private fun saveDocument(appCtx: Context, bytes: ByteArray, mime: String, fileName: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/Viblio")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = appCtx.contentResolver
            val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
                ?: throw IllegalStateException("Falha ao criar arquivo em Documentos.")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Fluxo indisponível.")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return "Salvo em Documentos/Viblio."
        }
        val dir = File(appCtx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: appCtx.filesDir, "Viblio").apply { mkdirs() }
        File(dir, fileName).writeBytes(bytes)
        return "Salvo em $fileName."
    }
}
