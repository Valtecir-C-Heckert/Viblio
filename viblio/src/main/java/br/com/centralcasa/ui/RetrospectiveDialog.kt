package br.com.centralcasa.ui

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
import br.com.viblio.share.*
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale

/**
 * Unified Reading Retrospective & Reading List dialog.
 * Lets the user switch between Month/Year, Magazine/List, and Stories/Feed (or PNG/PDF A4 for the annual list).
 */
class RetrospectiveDialog(
    private val activity: Activity,
    private val ui: DisplayUi,
    private val repo: LibraryRepository,
) {
    private enum class Scope(val label: String) {
        MONTH("Mês"),
        YEAR("Ano"),
    }

    private val planStore = AnnualPlanStore(activity)
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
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

    fun showYear(initialYear: Int) {
        val now = Calendar.getInstance()
        showUnified(
            initialScope = Scope.YEAR,
            initialYear = initialYear.coerceIn(2020, 2100),
            initialMonth = now.get(Calendar.MONTH) + 1,
        )
    }

    fun showMonth(initialYear: Int, initialMonth: Int) {
        showUnified(
            initialScope = Scope.MONTH,
            initialYear = initialYear.coerceIn(2020, 2100),
            initialMonth = initialMonth.coerceIn(1, 12),
        )
    }

    fun showRange(range: ReadingPeriodRange, @Suppress("UNUSED_PARAMETER") title: String, @Suppress("UNUSED_PARAMETER") slug: String) {
        val parts = range.start.split("-")
        val now = Calendar.getInstance()
        val year = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(2020, 2100) ?: now.get(Calendar.YEAR)
        val month = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 12) ?: (now.get(Calendar.MONTH) + 1)
        val isYear = range.start.endsWith("-01-01") && range.endExclusive.endsWith("-01-01")
        showUnified(
            initialScope = if (isYear) Scope.YEAR else Scope.MONTH,
            initialYear = year,
            initialMonth = month,
        )
    }

    private fun showUnified(
        initialScope: Scope,
        initialYear: Int,
        initialMonth: Int,
    ) {
        if (!uiAlive()) return
        close()

        var scope = initialScope
        var mode = RetrospectiveMode.MAGAZINE
        var year = initialYear
        var month = initialMonth
        var cardFormat = RetrospectiveFormat.STORIES
        var annualFormat = AnnualPlanExportFormat.PNG
        var includeEmptyMonths = true
        var onlyPlanned = false
        var busyIo = false

        val body = ui.column().apply { setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10)) }

        fun segBtn(label: String): TextView = TextView(activity).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            isFocusable = true
        }

        fun styleSeg(btn: TextView, active: Boolean) {
            btn.setTextColor(if (active) ui.background else ui.text)
            btn.background = if (active) {
                ui.pillShape(ui.accent, 14)
            } else {
                ui.pillShape(ui.activeSurface, 14, ui.lineColor)
            }
        }

        // Row 1: [ Mês | Ano ]    [ Revista | Lista ]
        val row1 = ui.row().apply { gravity = Gravity.CENTER_VERTICAL }
        body.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) })

        val scopeBtns = linkedMapOf<Scope, TextView>()
        Scope.entries.forEachIndexed { idx, s ->
            val btn = segBtn(s.label).apply { tag = "retro-scope:${s.name.lowercase(Locale.US)}" }
            scopeBtns[s] = btn
            row1.addView(btn, LinearLayout.LayoutParams(-2, -2).apply { if (idx == 0) marginEnd = ui.dp(5) })
        }

        row1.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))

        val modeBtns = linkedMapOf<RetrospectiveMode, TextView>()
        RetrospectiveMode.entries.forEachIndexed { idx, m ->
            val btn = segBtn(m.label).apply { tag = "retro-mode:${m.name.lowercase(Locale.US)}" }
            modeBtns[m] = btn
            row1.addView(btn, LinearLayout.LayoutParams(-2, -2).apply { if (idx == 0) marginEnd = ui.dp(5) })
        }

        // Row 2: ‹ Novembro 2026 ›   [ Stories | Feed ] (or [ PNG | PDF A4 ])
        val row2 = ui.row().apply { gravity = Gravity.CENTER_VERTICAL }
        body.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) })

        val navRow = ui.row().apply { gravity = Gravity.CENTER_VERTICAL }
        row2.addView(navRow, LinearLayout.LayoutParams(-2, -2))
        val prevBtn = TextView(activity).apply {
            text = "‹"
            textSize = 20f
            setTextColor(ui.accent)
            setPadding(ui.dp(6), ui.dp(2), ui.dp(8), ui.dp(2))
            isFocusable = true
        }
        val periodLabelView = TextView(activity).apply {
            textSize = 13f
            setTextColor(ui.text)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(ui.dp(2), 0, ui.dp(2), 0)
        }
        val nextBtn = TextView(activity).apply {
            text = "›"
            textSize = 20f
            setTextColor(ui.accent)
            setPadding(ui.dp(8), ui.dp(2), ui.dp(6), ui.dp(2))
            isFocusable = true
        }
        navRow.addView(prevBtn)
        navRow.addView(periodLabelView)
        navRow.addView(nextBtn)

        row2.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))

        val fmtLeftBtn = segBtn("Stories")
        val fmtRightBtn = segBtn("Feed")
        row2.addView(fmtLeftBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(5) })
        row2.addView(fmtRightBtn, LinearLayout.LayoutParams(-2, -2))

        // Row 3: Annual list filter toggles (only shown in Ano + Lista)
        val annualOptRow = ui.row().apply { gravity = Gravity.CENTER_VERTICAL }
        body.addView(annualOptRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) })
        val emptyBtn = segBtn("Jan–Dez")
        val plannedBtn = segBtn("Todos do ano")
        annualOptRow.addView(emptyBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(6) })
        annualOptRow.addView(plannedBtn, LinearLayout.LayoutParams(0, -2, 1f))

        // Preview container
        val previewFrame = FrameLayout(activity).apply {
            background = ui.pillShape(ui.activeSurface, 12, ui.lineColor)
        }
        val preview = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        previewView = preview
        val loadingLabel = TextView(activity).apply {
            text = "Gerando prévia…"
            textSize = 12f
            setTextColor(ui.muted)
            gravity = Gravity.CENTER
        }
        previewFrame.addView(preview, FrameLayout.LayoutParams(-1, -1))
        previewFrame.addView(loadingLabel, FrameLayout.LayoutParams(-1, -1))
        body.addView(previewFrame, LinearLayout.LayoutParams(-1, ui.dp(390)).apply { bottomMargin = ui.dp(6) })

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

        fun isAnnualList(): Boolean = scope == Scope.YEAR && mode == RetrospectiveMode.LIST
        fun isPdfActive(): Boolean = isAnnualList() && annualFormat == AnnualPlanExportFormat.PDF

        fun periodNavText(): String = if (scope == Scope.YEAR) {
            "$year"
        } else {
            val shortName = AnnualPlanCalculator.shortName(month).lowercase(Locale("pt", "BR"))
                .replaceFirstChar { it.titlecase(Locale("pt", "BR")) }
            "$shortName $year"
        }

        fun buildRetroData(): RetrospectiveData {
            val anchor = if (scope == Scope.YEAR) {
                String.format(Locale.US, "%04d-01-01", year)
            } else {
                String.format(Locale.US, "%04d-%02d-01", year, month)
            }
            val unit = if (scope == Scope.YEAR) ReadingPeriodUnit.YEAR else ReadingPeriodUnit.MONTH
            val range = ReadingPeriods.range(anchor, unit)
            val periodLabel = if (scope == Scope.YEAR) {
                "$year"
            } else {
                "${AnnualPlanCalculator.fullName(month)} $year"
            }
            return RetrospectiveBuilder.build(
                books = repo.books(),
                sessions = repo.sessions(),
                dates = repo.dates(),
                range = range,
                title = if (scope == Scope.YEAR) "Meu ano em livros" else "Meu mês em livros",
                periodLabel = periodLabel,
            )
        }

        fun buildAnnualListData(): AnnualPlanExportData {
            val plan = planStore.load(year) ?: AnnualReadingPlan(year = year)
            val summary = AnnualPlanCalculator.summarize(
                plan = plan,
                books = repo.books(true),
                sessions = repo.sessions(),
                dates = repo.dates(),
                currentBookId = repo.currentId(),
                nowMs = System.currentTimeMillis(),
            )
            return AnnualPlanExportData.from(
                summary = summary,
                includeEmptyMonths = includeEmptyMonths,
                onlyPlanned = onlyPlanned,
            )
        }

        fun currentSlug(): String = when {
            scope == Scope.YEAR && mode == RetrospectiveMode.LIST -> "viblio_lista_$year"
            scope == Scope.YEAR -> "viblio_retrospectiva_${year}_${cardFormat.name.lowercase(Locale.US)}"
            mode == RetrospectiveMode.LIST -> String.format(Locale.US, "viblio_lista_%04d_%02d_%s", year, month, cardFormat.name.lowercase(Locale.US))
            else -> String.format(Locale.US, "viblio_retrospectiva_%04d_%02d_%s", year, month, cardFormat.name.lowercase(Locale.US))
        }

        fun updateActionState() {
            val ready = currentBitmap != null && !busyIo
            saveBtn.text = if (isPdfActive()) "Salvar PDF" else "Salvar imagem"
            saveBtn.isEnabled = ready
            shareBtn.isEnabled = ready
            saveBtn.alpha = if (ready) 1f else 0.5f
            shareBtn.alpha = if (ready) 1f else 0.5f
        }

        fun syncControlStyles() {
            scopeBtns.forEach { (s, btn) -> styleSeg(btn, s == scope) }
            modeBtns.forEach { (m, btn) -> styleSeg(btn, m == mode) }
            periodLabelView.text = periodNavText()

            if (isAnnualList()) {
                fmtLeftBtn.text = "PNG"
                fmtRightBtn.text = "PDF A4"
                styleSeg(fmtLeftBtn, annualFormat == AnnualPlanExportFormat.PNG)
                styleSeg(fmtRightBtn, annualFormat == AnnualPlanExportFormat.PDF)
                annualOptRow.visibility = View.VISIBLE
                emptyBtn.text = if (includeEmptyMonths) "✓ Jan–Dez" else "Só meses com livros"
                plannedBtn.text = if (onlyPlanned) "✓ Só a ler" else "Todos do ano"
                styleSeg(emptyBtn, includeEmptyMonths)
                styleSeg(plannedBtn, onlyPlanned)
            } else {
                fmtLeftBtn.text = "Stories"
                fmtRightBtn.text = "Feed"
                styleSeg(fmtLeftBtn, cardFormat == RetrospectiveFormat.STORIES)
                styleSeg(fmtRightBtn, cardFormat == RetrospectiveFormat.FEED)
                annualOptRow.visibility = View.GONE
            }
        }

        fun repaint() {
            syncControlStyles()
            val epoch = ++renderEpoch
            val scopeSnap = scope
            val modeSnap = mode
            val cardFmtSnap = cardFormat
            val annualFmtSnap = annualFormat
            val accent = ui.accent
            val appCtx = activity.applicationContext
            loadingLabel.text = "Gerando prévia…"
            loadingLabel.visibility = View.VISIBLE
            statusInfo.text = ""
            preview.setImageDrawable(null)
            currentBitmap = null
            updateActionState()

            worker.execute {
                val outcome = runCatching {
                    when {
                        scopeSnap == Scope.YEAR && modeSnap == RetrospectiveMode.LIST -> {
                            val exportData = buildAnnualListData()
                            if (annualFmtSnap == AnnualPlanExportFormat.PDF) {
                                val (bmp, pages) = AnnualPlanExportRenderer.renderPdfPreview(appCtx, exportData, accent)
                                val bookTxt = if (exportData.totalBooks == 1) "1 livro" else "${exportData.totalBooks} livros"
                                bmp to "$bookTxt · PDF A4 ($pages ${if (pages == 1) "página" else "páginas"})"
                            } else {
                                val bmp = AnnualPlanExportRenderer.renderPng(appCtx, exportData, accent)
                                val bookTxt = if (exportData.totalBooks == 1) "1 livro" else "${exportData.totalBooks} livros"
                                bmp to "$bookTxt · PNG (${bmp.width}×${bmp.height})"
                            }
                        }
                        modeSnap == RetrospectiveMode.LIST -> {
                            val data = buildRetroData()
                            val bmp = RetrospectiveRenderer.renderMonthlyList(appCtx, data, cardFmtSnap, accent)
                            val count = data.showcaseBooks.size
                            val bookTxt = if (count == 1) "1 livro" else "$count livros"
                            bmp to "$bookTxt · ${cardFmtSnap.label}"
                        }
                        else -> {
                            val data = buildRetroData()
                            val bmp = RetrospectiveRenderer.render(appCtx, data, cardFmtSnap, accent)
                            val count = data.showcaseBooks.size
                            val bookTxt = if (count == 1) "1 livro" else "$count livros"
                            bmp to "$bookTxt · ${cardFmtSnap.label}"
                        }
                    }
                }
                mainHandler.post {
                    if (!uiAlive() || epoch != renderEpoch || previewView !== preview) {
                        outcome.getOrNull()?.first?.let { if (!it.isRecycled) it.recycle() }
                        return@post
                    }
                    outcome.fold(
                        onSuccess = { (bmp, info) ->
                            loadingLabel.visibility = View.GONE
                            currentBitmap = bmp
                            preview.setImageBitmap(bmp)
                            statusInfo.text = info
                        },
                        onFailure = {
                            loadingLabel.visibility = View.VISIBLE
                            loadingLabel.text = "Não foi possível gerar a prévia."
                            statusInfo.text = ""
                        },
                    )
                    updateActionState()
                }
            }
        }

        scopeBtns.forEach { (s, btn) ->
            btn.setOnClickListener {
                if (scope != s && !busyIo) {
                    scope = s
                    repaint()
                }
            }
        }
        modeBtns.forEach { (m, btn) ->
            btn.setOnClickListener {
                if (mode != m && !busyIo) {
                    mode = m
                    repaint()
                }
            }
        }
        prevBtn.setOnClickListener {
            if (busyIo) return@setOnClickListener
            if (scope == Scope.YEAR) {
                year = (year - 1).coerceIn(2020, 2100)
            } else {
                month--
                if (month < 1) {
                    month = 12
                    year = (year - 1).coerceIn(2020, 2100)
                }
            }
            repaint()
        }
        nextBtn.setOnClickListener {
            if (busyIo) return@setOnClickListener
            if (scope == Scope.YEAR) {
                year = (year + 1).coerceIn(2020, 2100)
            } else {
                month++
                if (month > 12) {
                    month = 1
                    year = (year + 1).coerceIn(2020, 2100)
                }
            }
            repaint()
        }
        fmtLeftBtn.setOnClickListener {
            if (busyIo) return@setOnClickListener
            if (isAnnualList()) {
                if (annualFormat != AnnualPlanExportFormat.PNG) {
                    annualFormat = AnnualPlanExportFormat.PNG
                    repaint()
                }
            } else if (cardFormat != RetrospectiveFormat.STORIES) {
                cardFormat = RetrospectiveFormat.STORIES
                repaint()
            }
        }
        fmtRightBtn.setOnClickListener {
            if (busyIo) return@setOnClickListener
            if (isAnnualList()) {
                if (annualFormat != AnnualPlanExportFormat.PDF) {
                    annualFormat = AnnualPlanExportFormat.PDF
                    repaint()
                }
            } else if (cardFormat != RetrospectiveFormat.FEED) {
                cardFormat = RetrospectiveFormat.FEED
                repaint()
            }
        }
        emptyBtn.setOnClickListener {
            if (!busyIo) {
                includeEmptyMonths = !includeEmptyMonths
                repaint()
            }
        }
        plannedBtn.setOnClickListener {
            if (!busyIo) {
                onlyPlanned = !onlyPlanned
                repaint()
            }
        }

        saveBtn = ui.action(actions, "Salvar imagem") {
            if (busyIo) return@action
            if (isPdfActive()) {
                busyIo = true
                updateActionState()
                val pdfName = AnnualPlanExportDialog.safeExportName(currentSlug(), "pdf")
                val accent = ui.accent
                val appCtx = activity.applicationContext
                worker.execute {
                    val outcome = runCatching {
                        val exportData = buildAnnualListData()
                        savePdfToDocuments(appCtx, exportData, accent, pdfName)
                    }
                    mainHandler.post {
                        busyIo = false
                        if (!uiAlive()) return@post
                        updateActionState()
                        outcome.fold(
                            onSuccess = { msg -> Toast.makeText(activity, msg, Toast.LENGTH_LONG).show() },
                            onFailure = { Toast.makeText(activity, "Não foi possível salvar o PDF.", Toast.LENGTH_LONG).show() },
                        )
                    }
                }
            } else {
                val bmp = currentBitmap ?: return@action
                busyIo = true
                updateActionState()
                val cleanName = safePngName(currentSlug())
                saveToGalleryAsync(bmp, cleanName) {
                    busyIo = false
                    if (uiAlive()) updateActionState()
                }
            }
        }.apply {
            minHeight = ui.dp(40)
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(40), 1f).apply { marginEnd = ui.dp(8) }
        }

        shareBtn = ui.action(actions, "Compartilhar", primary = true) {
            if (busyIo) return@action
            if (isPdfActive()) {
                busyIo = true
                updateActionState()
                val pdfName = AnnualPlanExportDialog.safeExportName(currentSlug(), "pdf")
                val accent = ui.accent
                val appCtx = activity.applicationContext
                worker.execute {
                    val outcome = runCatching {
                        val exportData = buildAnnualListData()
                        val file = File(ViblioShareProvider.directory(appCtx), pdfName)
                        AnnualPlanExportRenderer.renderPdf(appCtx, exportData, accent, file)
                        ViblioShareProvider.pruneOld(appCtx)
                        ViblioShareProvider.uriFor(pdfName)
                    }
                    mainHandler.post {
                        busyIo = false
                        if (!uiAlive()) return@post
                        updateActionState()
                        outcome.fold(
                            onSuccess = { uri ->
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/pdf"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    clipData = ClipData.newRawUri("Lista de leitura $year", uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { activity.startActivity(Intent.createChooser(send, "Compartilhar lista")) }
                                    .onFailure { Toast.makeText(activity, "Não foi possível compartilhar o PDF.", Toast.LENGTH_LONG).show() }
                            },
                            onFailure = { Toast.makeText(activity, "Não foi possível preparar o PDF.", Toast.LENGTH_LONG).show() },
                        )
                    }
                }
            } else {
                val bmp = currentBitmap ?: return@action
                busyIo = true
                updateActionState()
                val cleanName = safePngName(currentSlug())
                sharePngAsync(bmp, cleanName) {
                    busyIo = false
                    if (uiAlive()) updateActionState()
                }
            }
        }.apply {
            minHeight = ui.dp(40)
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(40), 1f)
        }

        repaint()
        dialog = AlertDialog.Builder(activity)
            .setTitle("Retrospectiva")
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton("Fechar") { _, _ -> close() }
            .create().also { d ->
                d.setOnDismissListener {
                    renderEpoch++
                    preview.setImageDrawable(null)
                    if (previewView === preview) previewView = null
                    currentBitmap = null
                    if (dialog === d) dialog = null
                }
                d.show()
                d.window?.setBackgroundDrawable(ui.shape(ui.surface, 0))
            }
    }

    private fun sharePngAsync(bitmap: Bitmap, fileName: String, done: () -> Unit) {
        val appCtx = activity.applicationContext
        val safeName = safePngName(fileName)
        worker.execute {
            val result = runCatching {
                val dir = ViblioShareProvider.directory(appCtx)
                val outFile = File(dir, safeName)
                val tmpFile = File.createTempFile("wrapped-", ".tmp", dir)
                try {
                    FileOutputStream(tmpFile).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    if (!tmpFile.renameTo(outFile)) {
                        tmpFile.copyTo(outFile, overwrite = true)
                    }
                } finally {
                    if (tmpFile.exists()) tmpFile.delete()
                }
                ViblioShareProvider.pruneOld(appCtx)
                ViblioShareProvider.uriFor(safeName)
            }
            mainHandler.post {
                done()
                if (!uiAlive()) return@post
                result.fold({ uri ->
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri("Retrospectiva Viblio", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { activity.startActivity(Intent.createChooser(send, "Compartilhar retrospectiva")) }
                        .onFailure { Toast.makeText(activity, "Não foi possível compartilhar a imagem.", Toast.LENGTH_LONG).show() }
                }, {
                    Toast.makeText(activity, "Não foi possível compartilhar a imagem.", Toast.LENGTH_LONG).show()
                })
            }
        }
    }

    private fun saveToGalleryAsync(bitmap: Bitmap, fileName: String, done: () -> Unit) {
        if (Build.VERSION.SDK_INT < 29) {
            sharePngAsync(bitmap, fileName, done)
            return
        }
        val appCtx = activity.applicationContext
        val safeName = safePngName(fileName)
        worker.execute {
            val result = runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Viblio")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = appCtx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore retornou vazio")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                    } ?: throw IllegalStateException("Sem acesso de escrita")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (err: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw err
                }
            }
            mainHandler.post {
                done()
                if (!uiAlive()) return@post
                result.fold({
                    Toast.makeText(activity, "Salva em Fotos/Viblio.", Toast.LENGTH_SHORT).show()
                }, {
                    Toast.makeText(activity, "Não foi possível salvar na galeria.", Toast.LENGTH_LONG).show()
                })
            }
        }
    }

    private fun savePdfToDocuments(
        appCtx: Context,
        data: AnnualPlanExportData,
        accent: Int,
        fileName: String,
    ): String {
        val tempFile = File(ViblioShareProvider.directory(appCtx), "tmp_$fileName")
        try {
            AnnualPlanExportRenderer.renderPdf(appCtx, data, accent, tempFile)
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/Viblio")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = appCtx.contentResolver
                val collection = MediaStore.Files.getContentUri("external")
                val uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("Falha ao criar PDF em Documentos.")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        tempFile.inputStream().use { input -> input.copyTo(out) }
                    } ?: throw IllegalStateException("Fluxo indisponível.")
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                return "PDF salvo em Documentos/Viblio."
            }
            val dir = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: activity.filesDir, "Viblio").apply { mkdirs() }
            val dest = File(dir, fileName)
            tempFile.copyTo(dest, overwrite = true)
            return "PDF salvo em ${dest.name}."
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    companion object {
        internal fun safePngName(raw: String): String {
            val stem = raw.lowercase(Locale.US)
                .removeSuffix(".png")
                .replace(Regex("[^a-z0-9_-]"), "_")
                .trim('_')
                .ifBlank { "viblio_retrospectiva" }
                .take(56)
            return "$stem.png"
        }
    }
}
