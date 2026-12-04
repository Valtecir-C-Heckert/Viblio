package br.com.viblio

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.view.Gravity
import android.widget.ImageView
import android.widget.ProgressBar
import br.com.viblio.ui.SearchPanel
import br.com.viblio.ui.AccountPanel
import br.com.centralcasa.R
import br.com.centralcasa.ui.BooksPanel
import br.com.centralcasa.ui.DisplayUi
import br.com.centralcasa.ui.ReadingScrollView

/** Standalone collection host: no home services, cameras or media integrations. */
class ViblioActivity : Activity() {
    private lateinit var accounts:br.com.viblio.account.AccountManager
    private lateinit var homeAssistant:br.com.viblio.homeassistant.HomeAssistantBridge
    private lateinit var catalog:br.com.viblio.catalog.ViblioCatalog
    private lateinit var library: BooksPanel
    private lateinit var ui: DisplayUi
    private lateinit var root: FrameLayout
    private lateinit var scroll: ReadingScrollView
    private lateinit var content: LinearLayout
    private var statistics:BooksPanel?=null
    private lateinit var navigation:LinearLayout
    private lateinit var composerDock:FrameLayout
    private lateinit var search:SearchPanel
    private lateinit var account:AccountPanel
    private lateinit var friends:br.com.viblio.ui.SocialPanel
    private var tab="shelf"
    private var returnFromDetailTab:String?=null
    private var offline=false
    private var scanTarget:String?=null
    private var scanProfile:String?=null
    private var scanEditor:String?=null
    private fun launchIsbnScanner(target:String){
        if(needsLogin())return
        scanTarget=target;scanProfile=br.com.centralcasa.books.LibraryProfiles.database(this);scanEditor=library.editingId
        startActivityForResult(Intent(this,br.com.viblio.scanner.BarcodeScannerActivity::class.java),920)
    }
    private fun needsLogin()= !accounts.signedIn && !offline
    private val navigationCovers=java.util.concurrent.Executors.newSingleThreadExecutor()
    private val socialSummaryWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var socialSummaryConn:br.com.viblio.account.AccountConnection?=null
    private var socialSummary=br.com.viblio.reminder.SocialSummary()
    private val socialBadgeCount get()=socialSummary.total
    private var lastSummaryFetchMs=0L
    private val socialSummaryPoll=object:Runnable {
        override fun run() {
            if(!stopped && !isDestroyed && ::accounts.isInitialized && accounts.signedIn) {
                refreshSocialSummary(force=true)
                root.postDelayed(this, 45_000L)
            }
        }
    }
    private var stopped=false
    private var needsRender=false
    private var started=false
    private var themeBookKey:String?=null
    private var observedShelfPages=mutableMapOf<String,Int>()
    private var observedCurrentBookId:String?=null
    private fun refreshSocialSummary(force:Boolean=false) {
        if(!::accounts.isInitialized || isDestroyed) return
        if(!accounts.signedIn) {
            if(socialSummary.total!=0){
                socialSummary=br.com.viblio.reminder.SocialSummary()
                if(::friends.isInitialized) friends.updateSocialSummary(socialSummary)
                if(!stopped && !needsLogin())render()
            }
            return
        }
        val now=System.currentTimeMillis()
        if(!force && now-lastSummaryFetchMs<15_000L) return
        lastSummaryFetchMs=now
        val expectedProfile=br.com.centralcasa.books.LibraryProfiles.database(this)
        val appCtx=applicationContext
        val currentlyInFriends=tab=="friends"
        val currentlyInClubs=currentlyInFriends && ::friends.isInitialized && friends.isViewingClubs
        socialSummaryWorker.execute {
            val summary=br.com.viblio.reminder.SocialNotifier.fetchSummaryBlocking(appCtx){ socialSummaryConn=it }
            socialSummaryConn=null
            if(summary==null) return@execute
            if(!currentlyInFriends && br.com.viblio.reminder.SocialNotifier.isEnabled(appCtx)) {
                br.com.viblio.reminder.SocialNotifier.maybeNotifyWithCoverBlocking(appCtx, summary) { socialSummaryConn=it }
                socialSummaryConn=null
            }
            root.post {
                if(!isDestroyed && accounts.signedIn && br.com.centralcasa.books.LibraryProfiles.database(this)==expectedProfile){
                    if(tab=="friends" && (summary.clubsTotal==0 || (::friends.isInitialized && friends.isViewingClubs) || currentlyInClubs)) {
                        br.com.viblio.reminder.SocialNotifier.markSeen(this,summary)
                    }
                    val prev=socialSummary
                    socialSummary=summary
                    if(::friends.isInitialized) friends.updateSocialSummary(summary)
                    if(prev.total!=summary.total && !stopped && !needsLogin()) render()
                }
            }
        }
    }
    private fun snapshotShelfPages() {
        observedShelfPages.clear()
        library.repository.books().forEach { if (!it.archived && it.pagesKnown) observedShelfPages[it.id] = it.currentPage }
        observedCurrentBookId = library.repository.currentId()
    }
    private fun syncShelfProgressToClubsIfChanged() {
        val books = library.repository.books().filter { !it.archived && it.pagesKnown }
        val curId = library.repository.currentId()
        val changedBooks = books.filter { b ->
            val prev = observedShelfPages[b.id]
            prev != null && prev != b.currentPage
        }
        val currentSwitched = curId != null && curId != observedCurrentBookId
        observedShelfPages.clear()
        books.forEach { observedShelfPages[it.id] = it.currentPage }
        observedCurrentBookId = curId
        if (!accounts.signedIn || !::friends.isInitialized) return
        val target = changedBooks.firstOrNull()
            ?: if (currentSwitched) books.firstOrNull { it.id == curId } else null
        if (target != null) friends.syncCurrentBookProgress(target)
        else friends.retryPendingClubProgressSync(books)
    }
    private fun cachedIntroCoverColor():Int {
        if(needsLogin())return ui.accent
        val prefs=getSharedPreferences("viblio_intro",MODE_PRIVATE)
        return if(prefs.contains("cover_color"))prefs.getInt("cover_color",ui.accent) else ui.accent
    }
    private fun saveIntroCoverColor(color:Int?) {
        val editor=getSharedPreferences("viblio_intro",MODE_PRIVATE).edit()
        if(color==null)editor.remove("cover_color") else editor.putInt("cover_color",color)
        editor.apply()
    }
    private var pendingThemeWave = false
    private var deferredThemeColor: Int? = null
    private var hasDeferredThemeColor = false
    private var themeWaveInFlight = false
    private fun isGlobalThemeVisible(): Boolean {
        if (needsLogin() || stopped) return false
        return when (tab) {
            "shelf" -> library.isShelf
            "search", "stats", "account" -> true
            "friends" -> !friends.isInsideClub
            else -> false
        }
    }
    private fun scheduleGlobalThemeWave(source: BooksPanel, key: String) {
        if (themeWaveInFlight) return
        themeWaveInFlight = true
        // Wait for scroll restoration (scroll.post / grid.post) + one settled layout pass
        // before capturing the full-res old-palette snapshot at the exact final scrollY.
        scroll.post {
            root.post {
                themeWaveInFlight = false
                if (isDestroyed || stopped || library !== source || themeBookKey != key || needsLogin() || !hasDeferredThemeColor) return@post
                if (!isGlobalThemeVisible()) return@post
                val targetColor = deferredThemeColor
                hasDeferredThemeColor = false
                deferredThemeColor = null
                val savedScrollY = scroll.scrollY
                val snap = br.com.viblio.ui.DiagonalThemeRevealView.captureSnapshot(root)
                val changed = ui.readingColor(targetColor)
                if (changed) {
                    render()
                    scroll.scrollTo(0, savedScrollY)
                    scroll.post { if (!isDestroyed && !stopped) scroll.scrollTo(0, savedScrollY) }
                    if (snap != null) br.com.viblio.ui.DiagonalThemeRevealView.play(root, snap, ui.accent)
                } else if (snap != null && !snap.isRecycled) {
                    snap.recycle()
                }
            }
        }
    }
    private fun updateReadingTheme(){
        if(needsLogin()){
            themeBookKey=null;pendingThemeWave=false;hasDeferredThemeColor=false;deferredThemeColor=null
            ui.readingColor(null);saveIntroCoverColor(null);return
        }
        val source=library;val key=source.currentAppearanceKey()
        if(key==themeBookKey){
            if(hasDeferredThemeColor && isGlobalThemeVisible() && !themeWaveInFlight){
                scheduleGlobalThemeWave(source,key)
            }
            return
        }
        themeBookKey=key
        val animateWave=pendingThemeWave
        pendingThemeWave=false
        hasDeferredThemeColor=false
        deferredThemeColor=null
        navigationCovers.execute {
            val color=runCatching {source.currentReadingColor()}.getOrNull()
            root.post {
                if(isDestroyed || library!==source || themeBookKey!=key || needsLogin()) return@post
                val preview=DisplayUi(this).apply { scopedReadingColor(color) }
                saveIntroCoverColor(preview.accent)
                introView?.updateCoverColor(preview.accent)

                if(!animateWave || !ui.rectilinear || !br.com.viblio.ui.animatorsEnabled()){
                    if(ui.readingColor(color)) render()
                    return@post
                }
                deferredThemeColor=color
                hasDeferredThemeColor=true
                if(isGlobalThemeVisible()){
                    scheduleGlobalThemeWave(source,key)
                }
            }
        }
    }
    private val positions=mutableMapOf<String,Int>()

    companion object {
        private var introPlayed = false
    }
    private var introView: br.com.viblio.ui.ViblioIntroView? = null
    private lateinit var pullBadge: FrameLayout
    private lateinit var pullIcon: ImageView
    private lateinit var pullSpinner: ProgressBar
    private var pullSpinning = false
    private val pullTimeout = Runnable { stopPullSpinner() }
    private lateinit var updateToastBar: LinearLayout
    private lateinit var updateToastLabel: android.widget.TextView
    private lateinit var updateToastAction: android.widget.TextView
    private lateinit var updateToastClose: android.widget.TextView
    private lateinit var updateToastProgressWrap: FrameLayout
    private lateinit var updateToastProgressFill: android.view.View
    private var availableUpdate: br.com.viblio.account.AppUpdateRelease? = null
    private var updateToastDismissedTag: String? = null
    @Volatile private var updateDownloading = false
    private var updateStatusText: String? = null
    private var updateProgressPct = 0
    private var pendingInstallRelease: br.com.viblio.account.AppUpdateRelease? = null
    private val updateWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun purgeRemovedCustomShelves() {
        val prefs = getSharedPreferences(br.com.centralcasa.books.LibraryProfiles.settings(this), MODE_PRIVATE)
        if (prefs.contains("SHELF_CUSTOM_SHELVES")) {
            prefs.edit().remove("SHELF_CUSTOM_SHELVES").commit()
            if (::accounts.isInitialized && accounts.signedIn) accounts.localChanged()
        }
    }

    private fun migrateLightNovelsToMangaOnce() {
        val dbKey = "ln_to_manga:${br.com.centralcasa.books.LibraryProfiles.database(this)}"
        val localPrefs = getSharedPreferences("viblio_local_migrations", MODE_PRIVATE)
        if (localPrefs.getBoolean(dbKey, false)) return
        val moved = runCatching { library.repository.migrateLightNovelsToManga() }.getOrDefault(0)
        localPrefs.edit().putBoolean(dbKey, true).apply()
        if (moved > 0 && ::accounts.isInitialized && accounts.signedIn) accounts.localChanged()
    }

    private fun checkAppUpdateSilently() {
        if (isDestroyed) return
        val appCtx = applicationContext
        val current = br.com.viblio.account.AppUpdateChecker.currentVersion(appCtx)
        if (!updateDownloading && pendingInstallRelease == null) {
            updateWorker.execute { br.com.viblio.account.AppUpdateChecker.cleanupUpdates(appCtx) }
        }
        br.com.viblio.account.AppUpdateChecker.cachedNewerRelease(appCtx, current.versionName)?.let { cached ->
            availableUpdate = cached
            refreshUpdateToastVisibility()
        }
        if (!br.com.viblio.account.AppUpdateChecker.shouldAutoCheck(appCtx)) return
        updateWorker.execute {
            val found = runCatching { br.com.viblio.account.AppUpdateChecker.fetchLatestNewer(current.versionName) }
            found.onSuccess { release ->
                br.com.viblio.account.AppUpdateChecker.recordCheckResult(appCtx, release)
                root.post {
                    if (!isDestroyed) {
                        availableUpdate = release
                        refreshUpdateToastVisibility()
                    }
                }
            }
        }
    }

    private fun setUpdateProgressBar(pct: Int) {
        updateProgressPct = pct.coerceIn(0, 100)
        if (!::updateToastProgressWrap.isInitialized) return
        val visible = updateDownloading
        updateToastProgressWrap.visibility = if (visible) android.view.View.VISIBLE else android.view.View.GONE
        if (visible) {
            updateToastProgressWrap.post {
                val totalW = updateToastProgressWrap.width
                if (totalW > 0) {
                    val w = ((totalW * updateProgressPct) / 100).coerceIn(0, totalW)
                    updateToastProgressFill.layoutParams = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.MATCH_PARENT)
                }
            }
        }
    }

    private fun startInAppUpdate(release: br.com.viblio.account.AppUpdateRelease) {
        if (isDestroyed || updateDownloading) return
        if (!br.com.viblio.account.AppUpdateChecker.isAllowedApkUrl(release.apkUrl)) {
            android.widget.Toast.makeText(this, "Endereço de atualização inválido.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            pendingInstallRelease = release
            android.widget.Toast.makeText(this, "Ative 'Permitir desta fonte' e volte para instalar.", android.widget.Toast.LENGTH_LONG).show()
            val settingsIntent = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:$packageName"),
            )
            runCatching { startActivity(settingsIntent) }.onFailure {
                pendingInstallRelease = null
                android.widget.Toast.makeText(this, "Não foi possível abrir as permissões de instalação.", android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        availableUpdate = release
        updateToastDismissedTag = null
        updateDownloading = true
        updateStatusText = "Baixando ${release.version}…"
        setUpdateProgressBar(2)
        refreshUpdateToastVisibility()
        val appCtx = applicationContext
        val currentVer = br.com.viblio.account.AppUpdateChecker.currentVersion(appCtx).versionName
        updateWorker.execute {
            val result = runCatching {
                val resolved = if (release.sumsUrl != null) release else {
                    br.com.viblio.account.AppUpdateChecker.fetchLatestNewer(currentVer)
                        ?.takeIf { it.tag == release.tag && it.sumsUrl != null }
                        ?.also { br.com.viblio.account.AppUpdateChecker.recordCheckResult(appCtx, it) }
                        ?: release
                }
                val apkFile = br.com.viblio.account.AppUpdateChecker.downloadAndVerifyApk(appCtx, resolved) { pct ->
                    root.post {
                        if (!isDestroyed && updateDownloading) {
                            updateStatusText = if (pct >= 99) "Verificando assinatura…" else "Baixando ${resolved.version}… $pct%"
                            setUpdateProgressBar(pct)
                            refreshUpdateToastVisibility()
                        }
                    }
                }
                root.post {
                    if (!isDestroyed) {
                        updateStatusText = "Abrindo instalador…"
                        setUpdateProgressBar(100)
                        refreshUpdateToastVisibility()
                    }
                }
                br.com.viblio.account.AppUpdateChecker.installApk(appCtx, apkFile)
            }
            root.post {
                updateDownloading = false
                updateStatusText = null
                setUpdateProgressBar(0)
                if (!isDestroyed) {
                    refreshUpdateToastVisibility()
                    result.onFailure { err ->
                        android.widget.Toast.makeText(
                            this@ViblioActivity,
                            err.message ?: "Não foi possível atualizar o aplicativo.",
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
    }

    private fun refreshUpdateToastVisibility() {
        if (!::updateToastBar.isInitialized) return
        val release = availableUpdate
        val show = (updateDownloading || (release != null && release.tag != updateToastDismissedTag)) &&
            !needsLogin() &&
            (!::composerDock.isInitialized || composerDock.visibility != android.view.View.VISIBLE)
        if (show) {
            updateToastLabel.text = updateStatusText ?: "Nova versão ${release?.version.orEmpty()}"
            updateToastAction.visibility = if (updateDownloading) android.view.View.GONE else android.view.View.VISIBLE
            updateToastClose.visibility = if (updateDownloading) android.view.View.GONE else android.view.View.VISIBLE
            updateToastProgressWrap.visibility = if (updateDownloading) android.view.View.VISIBLE else android.view.View.GONE
            updateToastBar.visibility = android.view.View.VISIBLE
        } else {
            updateToastBar.visibility = android.view.View.GONE
        }
    }

    private fun updateToastTheme(theme: DisplayUi) {
        if (!::updateToastBar.isInitialized) return
        val gallery = br.com.centralcasa.data.LocalSettings(this).galleryUiStyle()
        updateToastBar.background = if (gallery) {
            theme.pillShape(theme.activeSurface, 10, theme.galleryHairline(95))
        } else {
            theme.outlined(theme.surface, theme.lineColor, 0)
        }
        updateToastBar.clipToOutline = gallery
        updateToastLabel.setTextColor(theme.text)
        updateToastAction.setTextColor(theme.accent)
        updateToastAction.background = if (gallery) {
            theme.pillRipple(Color.TRANSPARENT, 8)
        } else {
            theme.ripple(Color.TRANSPARENT, 0)
        }
        updateToastClose.setTextColor(theme.muted)
        updateToastProgressWrap.setBackgroundColor(theme.galleryHairline(90))
        updateToastProgressFill.setBackgroundColor(theme.accent)
        refreshUpdateToastVisibility()
    }

    private fun stopPullSpinner() {
        pullSpinning = false
        if (::pullBadge.isInitialized) {
            pullBadge.animate().translationY(-ui.dp(48).toFloat()).alpha(0f).setDuration(160).withEndAction {
                if (!pullSpinning) pullBadge.visibility = android.view.View.GONE
            }.start()
        }
    }

    private fun updatePullTheme(theme: DisplayUi) {
        if (!::pullBadge.isInitialized) return
        (pullBadge.background as? android.graphics.drawable.GradientDrawable)?.apply {
            setColor(theme.galleryPill(242))
            setStroke(theme.dp(1).coerceAtLeast(1), theme.lineColor)
        }
        pullIcon.setImageDrawable(theme.symbol("refresh", theme.accent, 18))
        pullSpinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(theme.accent)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if(android.os.Build.VERSION.SDK_INT >= 31){
            splashScreen.setOnExitAnimationListener { it.remove() }
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
        ui = DisplayUi(this).apply {readingColor(null)}
        root = FrameLayout(this)
        content = ui.column().apply { setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(24)) }
        scroll = ReadingScrollView(this).apply {
            id = R.id.content_scroll; isFillViewport = true
            clipToPadding = false
            addView(content, FrameLayout.LayoutParams(-1, -2))
        }
        pullIcon = ImageView(this).apply {
            setImageDrawable(ui.symbol("refresh", ui.accent, 18))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        pullSpinner = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(ui.accent)
            visibility = android.view.View.GONE
            contentDescription = "Atualizando"
        }
        pullBadge = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(ui.galleryPill(242))
                setStroke(ui.dp(1).coerceAtLeast(1), ui.lineColor)
            }
            elevation = ui.dp(8).toFloat()
            visibility = android.view.View.GONE
            alpha = 0f
            translationY = -ui.dp(48).toFloat()
            addView(pullIcon, FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
            addView(pullSpinner, FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        }
        updateToastLabel = android.widget.TextView(this).apply {
            textSize = 12.5f
            setTextColor(ui.text)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        updateToastAction = android.widget.TextView(this).apply {
            tag = "app-update-toast-action"
            text = "Atualizar"
            textSize = 12.5f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(ui.accent)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            isFocusable = true
            setOnClickListener {
                val release = availableUpdate ?: return@setOnClickListener
                startInAppUpdate(release)
            }
        }
        updateToastClose = android.widget.TextView(this).apply {
            tag = "app-update-toast-close"
            text = "×"
            textSize = 18f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(ui.muted)
            contentDescription = "Dispensar aviso de atualização"
            isFocusable = true
            setOnClickListener {
                updateToastDismissedTag = availableUpdate?.tag
                refreshUpdateToastVisibility()
            }
        }
        updateToastProgressFill = android.view.View(this).apply {
            setBackgroundColor(ui.accent)
        }
        updateToastProgressWrap = FrameLayout(this).apply {
            setBackgroundColor(ui.galleryHairline(90))
            visibility = android.view.View.GONE
            addView(updateToastProgressFill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        val updateToastRow = ui.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(14), ui.dp(10), ui.dp(8), ui.dp(10))
            addView(updateToastLabel, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(8) })
            addView(updateToastAction, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(2) })
            addView(updateToastClose, LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)))
        }
        updateToastBar = ui.column().apply {
            tag = "app-update-toast"
            elevation = ui.dp(8).toFloat()
            visibility = android.view.View.GONE
            addView(updateToastRow, LinearLayout.LayoutParams(-1, -2))
            addView(updateToastProgressWrap, LinearLayout.LayoutParams(-1, ui.dp(2).coerceAtLeast(2)))
        }
        val scrollHost = FrameLayout(this).apply {
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            addView(pullBadge, FrameLayout.LayoutParams(ui.dp(38), ui.dp(38), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(updateToastBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(ui.dp(14), 0, ui.dp(14), ui.dp(12))
            })
        }
        scroll.canPullRefresh = {
            !pullSpinning && !needsLogin() && (tab == "friends" || (tab == "shelf" && accounts.signedIn && !library.isEditor))
        }
        scroll.onPullProgress = { progress, dragging ->
            if (!pullSpinning) {
                if (dragging && progress > 0.04f) {
                    pullBadge.animate().cancel()
                    pullBadge.visibility = android.view.View.VISIBLE
                    pullIcon.visibility = android.view.View.VISIBLE
                    pullSpinner.visibility = android.view.View.GONE
                    pullBadge.alpha = (progress * 1.4f).coerceIn(0f, 1f)
                    pullBadge.translationY = -ui.dp(32) + progress.coerceAtMost(1.3f) * ui.dp(52)
                    pullIcon.rotation = progress * 240f
                    val scale = if (progress >= 1f) 1.08f else 0.9f + progress * 0.1f
                    pullBadge.scaleX = scale; pullBadge.scaleY = scale
                } else if (!dragging) {
                    stopPullSpinner()
                }
            }
        }
        scroll.onPullRefresh = {
            pullSpinning = true
            pullBadge.animate().cancel()
            pullBadge.visibility = android.view.View.VISIBLE
            pullIcon.visibility = android.view.View.GONE
            pullSpinner.visibility = android.view.View.VISIBLE
            pullBadge.scaleX = 1f; pullBadge.scaleY = 1f
            pullBadge.animate().translationY(ui.dp(14).toFloat()).alpha(1f).setDuration(140).start()
            root.removeCallbacks(pullTimeout)
            if (tab == "friends") {
                if (accounts.signedIn && accounts.hasPendingOrError()) accounts.syncSilently(force = true)
                friends.triggerRefresh()
                refreshSocialSummary(force = true)
                root.postDelayed(pullTimeout, 10000L)
            } else if (tab == "shelf" && accounts.signedIn) {
                accounts.syncSilently(force = true)
                root.postDelayed(pullTimeout, 900L)
            } else {
                stopPullSpinner()
            }
        }
        val host=ui.column()
        root.addView(host,FrameLayout.LayoutParams(-1,-1))
        host.addView(scrollHost,LinearLayout.LayoutParams(-1,0,1f))
        composerDock=FrameLayout(this).apply { visibility=android.view.View.GONE }
        host.addView(composerDock,LinearLayout.LayoutParams(-1,-2))
        navigation=ui.row().apply { setPadding(ui.dp(12),ui.dp(6),ui.dp(12),ui.dp(6));background=ui.shape(ui.background,0) }
        host.addView(navigation,LinearLayout.LayoutParams(-1,ui.dp(72)))
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime())
                host.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                if (insets.isVisible(android.view.WindowInsets.Type.ime()) && composerDock.visibility == android.view.View.VISIBLE) {
                    scroll.post { scroll.fullScroll(android.view.View.FOCUS_DOWN) }
                }
                android.view.WindowInsets.CONSUMED
            } else {
                @Suppress("DEPRECATION")
                host.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                @Suppress("DEPRECATION")
                insets.consumeSystemWindowInsets()
            }
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        setContentView(root)
        accounts=br.com.viblio.account.AccountManager(this,changed={if(!accounts.signedIn)offline=false;if(accounts.signedIn && ::friends.isInitialized && ::library.isInitialized && !accounts.syncStatus().isPending && !accounts.syncStatus().isError)friends.retryPendingClubProgressSync(library.repository.books());if(needsLogin() || navigation.visibility==android.view.View.GONE || tab=="account")render()},reloaded=::reloadProfile,canReplace={::library.isInitialized && library.canReplaceLibrary && (statistics?.canReplaceLibrary ?: true) && (!::friends.isInitialized || friends.canReplaceLibrary)})
        accounts.onSyncUploaded={ if(::friends.isInitialized) friends.onLibrarySynced() }
        homeAssistant=br.com.viblio.homeassistant.HomeAssistantBridge(this)
        library=makeLibrary()
        catalog=br.com.viblio.catalog.ViblioCatalog(this,changed={force->accounts.localChanged();if(force || tab=="shelf" && !library.isEditor)render()},personalToken=accounts::catalogToken,personalMode=accounts::personalMode,scanner={launchIsbnScanner("editor")})
        library.catalog=catalog
        search=makeSearch()
        friends=makeFriends()
        snapshotShelfPages()
        purgeRemovedCustomShelves()
        migrateLightNovelsToMangaOnce()
        account=AccountPanel(this,ui,accounts,changed={accounts.localChanged();render()},shelf={switchTab("shelf")},backup={library.backupSettings()},onInstallUpdate=::startInAppUpdate)
        offline=state?.getBoolean("viblio.offline",false) ?: false
        scanTarget=state?.getString("scan.target");scanProfile=state?.getString("scan.profile");scanEditor=state?.getString("scan.editor")
        library.restoreState(state)
        search.restore(state);friends.restore(state)
        tab=state?.getString("viblio.tab").takeIf { it in listOf("shelf","search","stats","account","friends") } ?: "shelf"
        returnFromDetailTab=state?.getString("viblio.returnFromDetailTab").takeIf { it in listOf("search","stats","account","friends") }
        listOf("shelf","search","stats","account","friends").forEach { positions[it]=state?.getInt("viblio.position.$it",0) ?: 0 }
        render()
        val isDeepLink=intent?.action==Intent.ACTION_VIEW && intent.data?.scheme=="viblio"
        if(state==null && !needsLogin() && !isDeepLink && tab=="shelf" && library.repository.current()!=null){
            library.openCurrent()
        } else {
            scroll.post { scroll.scrollTo(0,positions[tab] ?: 0) }
        }
        root.requestApplyInsets()
        openIncomingReading(intent)
        if(state==null && !introPlayed && !isDeepLink && br.com.viblio.ui.ViblioIntroView.animatorsEnabled(this)){
            introPlayed=true
            val overlay=br.com.viblio.ui.ViblioIntroView(this,cachedIntroCoverColor()){
                introView?.let {view->root.removeView(view)}
                introView=null
            }
            introView=overlay
            root.addView(overlay,FrameLayout.LayoutParams(-1,-1))
            overlay.start()
        }
    }
    private fun makeSearch()=SearchPanel(this,ui,catalog,manual=::registerManual,scan={launchIsbnScanner("search")}) { record ->
            val open={ switchTab("shelf");library.addFromCatalog(record) }
            if(library.isEditor) AlertDialog.Builder(this).setTitle("Substituir cadastro?")
                .setMessage("Há um formulário em edição. Abrir outro cadastro descarta as alterações ainda não salvas.")
                .setPositiveButton("Abrir cadastro") { _,_->open() }.setNegativeButton("Continuar editando") { _,_->switchTab("shelf") }.show()
            else open()
        }
    private fun makeFriends()=br.com.viblio.ui.SocialPanel(this,ui,accounts){if(tab=="friends")render()}.apply {
        composerDock=this@ViblioActivity.composerDock
        onBackdrop={if(tab=="friends" && !needsLogin())applyBackground(displayTheme)}
        ownBooksProvider={ if(::library.isInitialized) library.repository.books() else emptyList() }
        onSocialActivityChanged={ refreshSocialSummary(force=true) }
        onOpenOwnBook={ bookId ->
            if(!library.isEditor && library.repository.book(bookId)!=null){
                returnFromDetailTab="friends"
                switchTab("shelf", keepReturn=true)
                library.openBook(bookId)
                scroll.post { scroll.scrollTo(0,0) }
                true
            } else false
        }
        clubCurrentBookInfo={ clubBook ->
            val matched=br.com.viblio.ui.ClubBookSync.findMatchingBook(library.repository.books(),library.repository.currentId(),clubBook)
            if(matched!=null){
                val draft=library.repository.draft()?.takeIf {it.bookId==matched.id}
                br.com.viblio.ui.ClubCurrentBookState(
                    bookId=matched.id,
                    currentPage=matched.currentPage,
                    startPage=draft?.startPage ?: matched.currentPage,
                    hasDraft=draft!=null,
                    draftRunning=draft?.runningSince!=null,
                    draftElapsedMs=draft?.let {library.repository.elapsed(it)} ?: 0L,
                )
            } else null
        }
        onClubProgressPauseDraft={ bookId ->
            if(library.repository.draft()?.let {it.bookId==bookId && it.runningSince!=null}==true){
                runCatching {library.repository.pause()}
            }
        }
        onClubProgressResumeDraft={ bookId ->
            if(library.repository.draft()?.let {it.bookId==bookId && it.runningSince==null}==true){
                runCatching {library.repository.start(bookId)}
            }
        }
        onClubProgressSaved={ clubBook, newPage, durationMs ->
            val matched=br.com.viblio.ui.ClubBookSync.findMatchingBook(library.repository.books(),library.repository.currentId(),clubBook)
            if(matched!=null && newPage in 0..matched.totalPages){
                runCatching {
                    if(durationMs!=null && durationMs>0L){
                        library.repository.recordReading(matched.id,matched.currentPage,newPage,durationMs)
                    } else if(matched.currentPage!=newPage){
                        library.repository.updateProgress(matched.id,newPage)
                    }
                }.onSuccess {
                    observedShelfPages[matched.id]=newPage
                    markClubProgressSynced(matched.id,newPage)
                    homeAssistant.changed()
                    accounts.localChanged()
                    refreshWidgetsAsync()
                }.onFailure { e ->
                    android.widget.Toast.makeText(this@ViblioActivity,e.message ?: "Não foi possível atualizar o livro na estante.",android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private var suppressIconSwitch = false
    override fun startActivity(intent: Intent?, options: Bundle?) {
        suppressIconSwitch = true
        super.startActivity(intent, options)
    }
    @Deprecated("Activity result API")
    override fun startActivityForResult(intent: Intent?, requestCode: Int, options: Bundle?) {
        suppressIconSwitch = true
        super.startActivityForResult(intent, requestCode, options)
    }
    private fun refreshWidgetsAsync(captureLastBook:Boolean=false) {
        val ctx = applicationContext
        br.com.viblio.widget.BaseViblioReadingWidget.refreshAsync(ctx)
        if(captureLastBook && !needsLogin() && !suppressIconSwitch && !isChangingConfigurations) {
            val coverName = runCatching { library.currentReadingCover() }.getOrNull()
            br.com.viblio.ui.DynamicAppIcon.applyForBookAsync(ctx) {
                coverName?.let { br.com.centralcasa.books.BookImages(ctx).coverColor(it) }
            }
        }
    }
    private fun makeLibrary()=BooksPanel(this,ui,{homeAssistant.changed();accounts.localChanged();syncShelfProgressToClubsIfChanged();refreshWidgetsAsync();if(tab=="shelf")render()}).apply {
        onAccount={switchTab("account")}
        onCurrentBookSelected={pendingThemeWave=true}
        onDetailBack={
            val origin=returnFromDetailTab
            if(origin!=null){
                returnFromDetailTab=null
                switchTab(origin)
                true
            } else false
        }
        accountMenuBadge={
            val s=accounts.syncStatus()
            val initial=accounts.username.ifBlank {accounts.email}.firstOrNull()?.uppercaseChar()?.toString() ?: "V"
            val ownBmp=accounts.cachedOwnAvatar()
            if(ownBmp==null && accounts.signedIn && accounts.avatar.isNotBlank()) accounts.loadOwnAvatar {}
            BooksPanel.AccountMenuBadge(
                title=accounts.username.takeIf(String::isNotBlank)?.let {"@$it"} ?: "Sua conta",
                initial=initial,
                statusLabel=s.label,
                isError=s.isError,
                isPending=s.isPending,
                isOffline=s.isOffline,
                avatarBitmap=ownBmp,
            )
        }
        jsonAllowed={accounts.signedIn && accounts.admin};useGroupedReadingHistory=true;useContrastCoverBorders=true;useSpineLayout=true;useCollectionInventory=true;useAsyncShelfImages=true;useCoverProgressColor=true;useManualShelfOrder=true;usePersonalArchive=true;separateShelfStatistics=true;pinchStep=1.4
    }
    private fun reloadProfile() {
        themeBookKey=null;ui.readingColor(null);saveIntroCoverColor(null);br.com.viblio.ui.DynamicAppIcon.applyForColorAsync(this,null)
        socialSummary=br.com.viblio.reminder.SocialSummary();lastSummaryFetchMs=0L;socialSummaryConn?.let { c -> socialSummaryWorker.execute { runCatching { c.cancel() } } };socialSummaryConn=null
        if(!accounts.signedIn)offline=false
        library.onStop();library.onDestroy();statistics?.onDestroy();statistics=null
        search.close();catalog.close();friends.close();friends=makeFriends()
        catalog=br.com.viblio.catalog.ViblioCatalog(this,changed={force->accounts.localChanged();refreshWidgetsAsync();if(force || tab=="shelf" && !library.isEditor)render()},personalToken=accounts::catalogToken,personalMode=accounts::personalMode,scanner={launchIsbnScanner("editor")})
        search=makeSearch();homeAssistant.close();homeAssistant=br.com.viblio.homeassistant.HomeAssistantBridge(this)
        library=makeLibrary().apply {catalog=this@ViblioActivity.catalog}
        snapshotShelfPages()
        purgeRemovedCustomShelves()
        migrateLightNovelsToMangaOnce()
        refreshWidgetsAsync()
        if(started){homeAssistant.start();if(tab=="shelf" && !needsLogin())library.onStart();refreshSocialSummary(force=true)};render()
    }
    public override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent);setIntent(intent);openIncomingReading(intent)
    }
    private fun openIncomingReading(incoming:Intent?) {
        if(incoming?.action!=Intent.ACTION_VIEW || incoming.data?.scheme!="viblio") return
        val host=incoming.data?.host
        if(host!="current" && host!="friends") return
        if(needsLogin())return
        val requestedSocialTab=incoming.data?.getQueryParameter("tab")
        // Consume deep link so configuration changes (rotation) never replay it.
        if(intent===incoming) setIntent(Intent(this, ViblioActivity::class.java))
        if(host=="friends") {
            val open={
                val targetSection=when {
                    requestedSocialTab in listOf("clubs","friends","feed") -> requestedSocialTab!!
                    socialSummary.clubsTotal>0 -> "clubs"
                    socialSummary.friendRequests>0 -> "friends"
                    else -> null
                }
                if(targetSection!=null) friends.openSection(targetSection)
                switchTab("friends", keepReturn=false, autoRouteSection=false)
                friends.triggerRefresh()
                refreshSocialSummary(force=true)
                scroll.post { scroll.scrollTo(0,0) }
            }
            if(library.isEditor) AlertDialog.Builder(this).setTitle("Abrir Amigos?")
                .setMessage("Há um formulário em edição. Abrir Amigos descarta as alterações ainda não salvas.")
                .setPositiveButton("Abrir Amigos") { _,_->open() }.setNegativeButton("Continuar editando",null).show()
            else open()
            return
        }
        val open={ switchTab("shelf");library.openCurrent();scroll.post { scroll.scrollTo(0,0) } }
        if(library.isEditor) AlertDialog.Builder(this).setTitle("Abrir livro atual?")
            .setMessage("Há um formulário em edição. Abrir a leitura descarta as alterações ainda não salvas.")
            .setPositiveButton("Abrir leitura") { _,_->open() }.setNegativeButton("Continuar editando",null).show()
        else if(library.canReplaceLibrary) open()
    }
    private fun switchTab(destination:String, keepReturn:Boolean=false, autoRouteSection:Boolean=true) {
        if(!keepReturn) returnFromDetailTab=null
        if(tab==destination) return
        positions[tab]=scroll.scrollY
        if(tab=="shelf") { library.clearPlanSelection(); library.onStop() }
        if(tab=="search") search.hide()
        if(tab=="friends") {friends.hide(resetSelection=!keepReturn);if(!keepReturn)positions["friends"]=0}
        tab=destination
        if(tab=="shelf" && started) library.onStart()
        if(tab=="friends") {
            if(autoRouteSection && !keepReturn) {
                when {
                    socialSummary.clubsTotal>0 -> friends.openSection("clubs")
                    socialSummary.friendRequests>0 -> friends.openSection("friends")
                }
            }
            if(accounts.signedIn) refreshSocialSummary(force=true)
        }
        render()
        scroll.post { scroll.scrollTo(0,positions[tab] ?: 0) }
    }
    private fun render() {
        if(stopped){needsRender=true;return}
        needsRender=false
        updateReadingTheme()
        content.setPadding(ui.dp(20),ui.dp(12),ui.dp(20),ui.dp(24))
        content.removeAllViews()
        composerDock.removeAllViews()
        composerDock.visibility=android.view.View.GONE
        if(needsLogin()){
            navigation.visibility=android.view.View.GONE
            refreshUpdateToastVisibility()
            applyBackground(ui)
            scroll.moveBook=null;scroll.pinchColumns=null;scroll.canPinchAt={_,_->false}
            account.renderLogin(content){offline=true;tab="shelf";if(library.repository.current()!=null)library.openCurrent() else render();if(started)library.onStart();scroll.scrollTo(0,0);openIncomingReading(intent)}
            return
        }
        when(tab) {
            "shelf"->library.render(content)
            "search"->search.render(content)
            "friends"->friends.render(content)
            "stats"->{
                val panel=statistics ?: BooksPanel(this,ui) { accounts.localChanged();if(tab=="stats") render() }.apply {
                    useRedesignedStatistics=true
                    separateShelfStatistics=true
                    planCatalogProvider={ catalog }
                    onOpenPlannedBook={ id ->
                        val origin=tab
                        returnFromDetailTab=origin
                        switchTab("shelf", keepReturn=true)
                        library.openBook(id)
                        scroll.post { scroll.scrollTo(0,0) }
                    }
                    onAddCatalogToShelf={ rec -> switchTab("shelf");library.addFromCatalog(rec) }
                    onRequestShelfBookForPlan={ year, month ->
                        val label="${br.com.centralcasa.books.AnnualPlanCalculator.fullName(month)} $year"
                        library.planSelectionTitle=label
                        library.onPlanBookSelected={ picked ->
                            library.clearPlanSelection()
                            statistics?.openPlanTab(year,month)
                            switchTab("stats")
                            statistics?.completePlanBookSelection(year,month,picked)
                        }
                        library.onCancelPlanSelection={
                            library.clearPlanSelection()
                            statistics?.openPlanTab(year,month)
                            switchTab("stats")
                        }
                        switchTab("shelf")
                        library.openShelf()
                        scroll.post { scroll.scrollTo(0,0) }
                    }
                    onRequestShelfBookForPurchase={ entryId, goalName, cycleId ->
                        library.planSelectionTitle=goalName
                        library.onPlanBookSelected={ picked ->
                            library.clearPlanSelection()
                            switchTab("stats")
                            statistics?.completePurchaseBookSelection(entryId,picked,cycleId)
                        }
                        library.onCancelPlanSelection={
                            library.clearPlanSelection()
                            switchTab("stats")
                            statistics?.completePurchaseBookSelection(entryId,null,cycleId)
                        }
                        switchTab("shelf")
                        library.openShelf()
                        scroll.post { scroll.scrollTo(0,0) }
                    }
                    prepareStatistics()
                    onStatisticsBack={switchTab("shelf")}
                }.also { statistics=it }
                panel.render(content)
            }
            else->account.render(content)
        }
        val hideNav=tab=="friends" && friends.hideNavigation
        navigation.visibility=if(hideNav)android.view.View.GONE else android.view.View.VISIBLE
        val navUi=if(tab=="friends")friends.displayTheme else if(tab=="shelf" && (library.isEditor || library.isDetail || library.isCollection))library.displayTheme() else ui
        applyBackground(navUi)
        updatePullTheme(navUi)
        updateToastTheme(navUi)
        if (pullSpinning && (tab != "friends" || !friends.isRefreshing)) {
            if (tab == "friends") { root.removeCallbacks(pullTimeout); stopPullSpinner() }
        }
        scroll.pinchStep=1.4
        scroll.moveBook = if(tab=="shelf" && (library.isDetail || library.isCollection)) library::moveBook else null
        scroll.pinchColumns = when {tab=="shelf" && (library.isShelf || library.isCollection)->library::pinchColumns;tab=="friends"->friends::pinchColumns;else->null}
        scroll.canPinchAt = { x,y->when(tab){"shelf"->library.canPinchColumnsAt(x,y);"friends"->friends.canPinchAt(x,y);else->false} }
        navigation.removeAllViews()
        listOf(Triple("current","Livro atual","books"),Triple("shelf","Estante","book_nav"),Triple("search","Pesquisa","search"),Triple("stats","Estatísticas","stats"),Triple("friends","Amigos","people")).forEach { (key,label,icon)->
            val selectedTab=if(tab=="shelf" && library.isCurrentReading)"current" else tab
            val item=navUi.column().apply { gravity=Gravity.CENTER;background=navUi.ripple(if(!navUi.rectilinear && selectedTab==key) navUi.activeSurface else Color.TRANSPARENT,14)
                setPadding(navUi.dp(4),navUi.dp(6),navUi.dp(4),navUi.dp(6))
                contentDescription=if(key=="friends" && socialBadgeCount>0) "$label, $socialBadgeCount pendências" else label
                isFocusable=true;isSelected=selectedTab==key
            }
            navigation.addView(item,LinearLayout.LayoutParams(0,-1,1f).apply { marginStart=navUi.dp(2);marginEnd=navUi.dp(2) })
            val image=ImageView(this).apply {
                when(key){
                    "current","shelf" -> setImageDrawable(if(selectedTab==key) br.com.viblio.ui.ViblioBookMarkDrawable(navUi.accent,Color.WHITE) else br.com.viblio.ui.ViblioBookMarkDrawable(navUi.muted,navUi.muted))
                    else -> setImageDrawable(navUi.symbol(icon,if(selectedTab==key) navUi.accent else navUi.muted,25))
                }
                importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            if(key=="friends" && socialBadgeCount>0){
                val iconHost=FrameLayout(this)
                iconHost.addView(image,FrameLayout.LayoutParams(navUi.dp(28),navUi.dp(28),Gravity.CENTER))
                val badge=android.widget.TextView(this).apply {
                    tag="friends-nav-badge"
                    text=if(socialBadgeCount>9) "9+" else socialBadgeCount.toString()
                    textSize=8.5f
                    gravity=Gravity.CENTER
                    includeFontPadding=false
                    setTextColor(navUi.background)
                    typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
                    background=navUi.pillShape(navUi.accent,8)
                    minWidth=navUi.dp(15)
                    setPadding(navUi.dp(3),0,navUi.dp(3),0)
                    importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                iconHost.addView(badge,FrameLayout.LayoutParams(-2,navUi.dp(15),Gravity.TOP or Gravity.END))
                item.addView(iconHost,LinearLayout.LayoutParams(navUi.dp(38),navUi.dp(28)))
            } else {
                item.addView(image,LinearLayout.LayoutParams(navUi.dp(28),navUi.dp(28)))
            }
            if(key=="current"){
                val source=library
                // Decode from the profile's local cover cache outside the UI thread.
                navigationCovers.execute {
                    // Synchronization may retire this profile while this queued job waits.
                    val cover=runCatching {source.currentReadingThumbnail()}.getOrNull()
                    image.post {
                        if(!isDestroyed && library===source && image.isAttachedToWindow && cover!=null){
                            image.clearColorFilter()
                            image.scaleType=ImageView.ScaleType.CENTER_CROP
                            image.layoutParams=LinearLayout.LayoutParams(navUi.dp(20),navUi.dp(28))
                            image.background=navUi.shape(Color.TRANSPARENT,3)
                            image.clipToOutline=true
                            image.setImageBitmap(cover)
                        }
                    }
                }
            }
            navUi.label(item,label,10,if(selectedTab==key) navUi.accent else navUi.muted).apply { gravity=Gravity.CENTER;importantForAccessibility=android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            item.setOnClickListener { when(key){"current"->openCurrentReading();"shelf"->openShelfTab();else->switchTab(key)} }
        }
    }
    private fun applyBackground(theme:DisplayUi){
        val libraryVisible=tab=="shelf" && !needsLogin()
        val friendsVisible=tab=="friends" && !needsLogin()
        val topGlow=(tab=="stats" || tab=="search" || tab=="account") && !needsLogin() && br.com.centralcasa.data.LocalSettings(this).galleryUiStyle()
        val color=if(libraryVisible)library.detailBackgroundColor() ?: theme.background else theme.background
        val backdrop=when {
            libraryVisible->library.screenBackground()
            friendsVisible->friends.screenBackground()
            topGlow->object:android.graphics.drawable.Drawable() {
                private val basePaint=android.graphics.Paint().apply {this.color=color}
                private val glowPaint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                private var lastW=0;private var lastH=0;private var radius=0f
                override fun draw(canvas:android.graphics.Canvas){
                    val b=bounds;val w=b.width();val h=b.height()
                    canvas.drawRect(b,basePaint)
                    if(w<=0 || h<=0)return
                    val cx=b.left+w*0.5f;val top=b.top.toFloat()
                    if(w!=lastW || h!=lastH){
                        lastW=w;lastH=h
                        radius=(w*0.78f).coerceAtLeast(theme.dp(260).toFloat())
                        glowPaint.shader=android.graphics.RadialGradient(
                            cx, top, radius,
                            intArrayOf(theme.tint(theme.accent,44), theme.tint(theme.accent,18), Color.TRANSPARENT),
                            floatArrayOf(0f,0.48f,1f),
                            android.graphics.Shader.TileMode.CLAMP,
                        )
                    }
                    canvas.save()
                    canvas.scale(1f,0.78f,cx,top)
                    canvas.drawCircle(cx,top,radius,glowPaint)
                    canvas.restore()
                }
                override fun setAlpha(alpha:Int){}
                override fun setColorFilter(colorFilter:android.graphics.ColorFilter?){}
                @Deprecated("Deprecated in Java")
                override fun getOpacity()=android.graphics.PixelFormat.OPAQUE
            }
            else->null
        }
        root.background=backdrop ?: theme.shape(color,0)
        navigation.setBackgroundColor(color)
        window.statusBarColor=Color.TRANSPARENT
        window.navigationBarColor=Color.TRANSPARENT
    }
    private fun openShelfTab(){
        returnFromDetailTab=null
        if(library.isShelf){switchTab("shelf");return}
        val open={switchTab("shelf");library.openShelf()}
        if(library.isEditor)AlertDialog.Builder(this).setTitle("Voltar à Estante?")
            .setMessage("Há alterações não salvas neste formulário.")
            .setPositiveButton("Voltar à Estante") {_,_->open()}.setNegativeButton("Continuar editando",null).show()
        else if(library.canReplaceLibrary)open()
        else android.widget.Toast.makeText(this,"Aguarde a operação atual.",android.widget.Toast.LENGTH_LONG).show()
    }
    private fun openCurrentReading(){
        returnFromDetailTab=null
        if(library.repository.current()==null){android.widget.Toast.makeText(this,"Nenhum livro atual. Escolha um livro na Estante.",android.widget.Toast.LENGTH_LONG).show();return}
        val open={switchTab("shelf");library.openCurrent();scroll.post {scroll.scrollTo(0,0)}}
        if(library.isEditor)AlertDialog.Builder(this).setTitle("Abrir livro atual?")
            .setMessage("Há alterações não salvas neste formulário.")
            .setPositiveButton("Abrir leitura") {_,_->open()}.setNegativeButton("Continuar editando",null).show()
        else if(library.canReplaceLibrary)open()
        else android.widget.Toast.makeText(this,"Conclua a organização ou aguarde a operação atual.",android.widget.Toast.LENGTH_LONG).show()
    }
    private fun registerManual(kind:String) {
        val open={ switchTab("shelf");library.addItem(kind) }
        if(library.isEditor) AlertDialog.Builder(this).setTitle("Substituir cadastro?")
            .setMessage("Há um formulário em edição. Abrir outro cadastro descarta as alterações ainda não salvas.")
            .setPositiveButton("Abrir cadastro") { _,_->open() }.setNegativeButton("Continuar editando") { _,_->switchTab("shelf") }.show()
        else open()
    }
    override fun onStart() { super.onStart();suppressIconSwitch=false;stopped=false;accounts.start();homeAssistant.start();started=true;if(tab=="shelf" && !needsLogin()) library.onStart();catalog.retry();if(br.com.viblio.reminder.ReadingReminder.isEnabled(this)) br.com.viblio.reminder.ReadingReminder.scheduleNext(this);if(accounts.signedIn && br.com.viblio.reminder.SocialNotifier.isEnabled(this)) br.com.viblio.reminder.SocialNotifier.schedule(this);if(accounts.signedIn){refreshSocialSummary();root.removeCallbacks(socialSummaryPoll);root.postDelayed(socialSummaryPoll,45_000L)};checkAppUpdateSilently();if(needsRender)render() }
    override fun onStop() { stopped=true;root.removeCallbacks(socialSummaryPoll);accounts.stop();homeAssistant.stop();started=false;library.onStop();if(tab=="search") search.hide();if(tab=="friends")friends.hide();refreshWidgetsAsync(captureLastBook=true);super.onStop() }
    override fun onResume() { super.onResume();val pendingRel=pendingInstallRelease;if(pendingRel!=null){pendingInstallRelease=null;if(android.os.Build.VERSION.SDK_INT<26 || packageManager.canRequestPackageInstalls())startInAppUpdate(pendingRel)};if(accounts.signedIn){friends.retryPendingClubProgressSync(library.repository.books());refreshSocialSummary()};if(tab=="search" || tab=="friends") render() }
    override fun onDestroy() { root.removeCallbacks(pullTimeout);root.removeCallbacks(socialSummaryPoll);introView?.cancel();introView=null;socialSummaryConn?.let { runCatching { it.cancel() } };socialSummaryConn=null;socialSummaryWorker.shutdownNow();updateWorker.shutdownNow();navigationCovers.shutdownNow();accounts.close();homeAssistant.close();search.close();catalog.close();friends.close();statistics?.onDestroy();library.onDestroy();super.onDestroy() }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putString("scan.target",scanTarget);outState.putString("scan.profile",scanProfile);outState.putString("scan.editor",scanEditor)
        outState.putBoolean("viblio.offline",offline)
        positions[tab]=scroll.scrollY;outState.putString("viblio.tab",tab)
        outState.putString("viblio.returnFromDetailTab",returnFromDetailTab)
        positions.forEach { (key,value)->outState.putInt("viblio.position.$key",value) }
        search.save(outState);friends.save(outState);library.saveState(outState);super.onSaveInstanceState(outState)
    }
    @Deprecated("Native collection navigation")
    override fun onBackPressed() {
        if(needsLogin()){super.onBackPressed();return}
        if(tab=="friends" && friends.back())return
        if(tab!="shelf") switchTab("shelf") else if(!library.back()) super.onBackPressed()
    }
    @Deprecated("Document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if(requestCode==920){
            val target=scanTarget;val profile=scanProfile;val editor=scanEditor
            scanTarget=null;scanProfile=null;scanEditor=null
            val isbn=data?.getStringExtra("isbn")?.let(br.com.centralcasa.books.Isbn::normalize)
            if(resultCode==RESULT_OK && isbn!=null && !needsLogin() && profile==br.com.centralcasa.books.LibraryProfiles.database(this)){
                if(target=="search" && tab=="search"){search.acceptIsbn(isbn);render()}
                else if(target=="editor" && tab=="shelf" && editor==library.editingId)library.acceptScannedIsbn(isbn)
            }
            return
        }
        if(requestCode==950){
            val uri=data?.data
            if(resultCode==RESULT_OK && uri!=null && accounts.signedIn){
                accounts.openAvatarCropFromUri(uri,ui)
            }
            return
        }
        library.onActivityResult(requestCode, resultCode, data)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (requestCode == 935) {
            statistics?.onReminderPermissionResult(granted)
            library.onReminderPermissionResult(granted)
            account.onReminderPermissionResult(granted)
        } else if (requestCode == 945) {
            if (granted && br.com.viblio.reminder.SocialNotifier.isEnabled(this)) {
                br.com.viblio.reminder.SocialNotifier.schedule(this)
            } else if (!granted) {
                br.com.viblio.reminder.SocialNotifier.setEnabled(this, false)
            }
            if (tab == "account") render()
        }
    }
}
