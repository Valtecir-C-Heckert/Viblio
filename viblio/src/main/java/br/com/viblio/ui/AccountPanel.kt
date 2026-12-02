package br.com.viblio.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import br.com.centralcasa.books.LibraryRepository
import br.com.centralcasa.data.LocalSettings
import br.com.centralcasa.ui.DisplayUi
import br.com.viblio.account.AccountManager
import java.util.Locale

class AccountPanel(
    private val activity: Activity,
    private val ui: DisplayUi,
    private val accounts: AccountManager,
    private val changed: () -> Unit,
    private val shelf: () -> Unit,
    private val backup: (() -> Unit)? = null,
    private val onInstallUpdate: ((br.com.viblio.account.AppUpdateRelease) -> Unit)? = null,
) {
    private var mode = "login"
    private var serverExpanded = false
    private var bootstrapExpanded = false
    private var adminExpanded = false
    private var pendingReminderPicker = false
    private val form = mutableMapOf<String, String>()

    fun renderLogin(parent: LinearLayout, offline: () -> Unit) {
        val page = object : LinearLayout(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = View.MeasureSpec.getSize(widthMeasureSpec).coerceAtMost(ui.dp(440))
                super.onMeasure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    heightMeasureSpec,
                )
            }
        }.apply { orientation = LinearLayout.VERTICAL }
        parent.addView(page, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        render(page, true, offline)
    }

    fun render(parent: LinearLayout, login: Boolean = false, offline: (() -> Unit)? = null) {
        if (login) {
            renderLoginScreen(parent, offline)
            return
        }
        renderAccountScreen(parent)
    }

    private fun renderAccountScreen(parent: LinearLayout) {
        val localSettings = LocalSettings(activity)
        val gallery = localSettings.galleryUiStyle()
        val hairlineColor = if (gallery) ui.galleryHairline(105) else ui.lineColor
        val dangerColor = 0xFFD98282.toInt()
        val warnColor = 0xFFF0A356.toInt()

        fun edText(
            value: CharSequence,
            sp: Float,
            color: Int,
            serif: Boolean = false,
            medium: Boolean = false,
        ) = TextView(activity).apply {
            text = value
            textSize = sp
            setTextColor(color)
            includeFontPadding = false
            typeface = when {
                serif -> Typeface.create("serif", Typeface.NORMAL)
                medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
        }

        fun addHairline(target: LinearLayout, topDp: Int = 0, bottomDp: Int = 0) {
            target.addView(
                View(activity).apply { setBackgroundColor(hairlineColor) },
                LinearLayout.LayoutParams(-1, ui.dp(1).coerceAtLeast(1)).apply {
                    if (topDp > 0) topMargin = ui.dp(topDp)
                    if (bottomDp > 0) bottomMargin = ui.dp(bottomDp)
                },
            )
        }

        fun addSectionLabel(target: LinearLayout, title: String, topDp: Int = 22) {
            target.addView(
                edText(title.uppercase(Locale.getDefault()), 10.5f, ui.muted, medium = true).apply {
                    letterSpacing = 0.12f
                },
                LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = ui.dp(topDp)
                    bottomMargin = ui.dp(8)
                },
            )
        }

        fun addRow(
            target: LinearLayout,
            label: String,
            trailing: String? = null,
            trailingColor: Int = ui.muted,
            showChevron: Boolean = false,
            tagName: String? = null,
            tnum: Boolean = false,
            onClick: () -> Unit,
        ) {
            val row = ui.row().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ui.dp(14), 0, ui.dp(14))
                minimumHeight = ui.dp(48)
                background = ui.ripple(Color.TRANSPARENT, 0)
                isFocusable = true
                contentDescription = if (trailing != null) "$label: $trailing" else label
                if (tagName != null) tag = tagName
                setOnClickListener { onClick() }
            }
            row.addView(
                edText(label, 14.5f, ui.text).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(12) },
            )
            if (trailing != null) {
                row.addView(
                    edText(trailing, 13f, trailingColor, medium = trailingColor == ui.accent).apply {
                        if (tnum) fontFeatureSettings = "tnum"
                        maxLines = 1
                    },
                    LinearLayout.LayoutParams(-2, -2).apply {
                        if (showChevron) marginEnd = ui.dp(6)
                    },
                )
            }
            if (showChevron) {
                row.addView(
                    edText("›", 16f, ui.muted),
                    LinearLayout.LayoutParams(-2, -2),
                )
            }
            target.addView(row, LinearLayout.LayoutParams(-1, -2))
        }

        val container = ui.column().apply {
            setPadding(ui.dp(6), 0, ui.dp(6), ui.dp(20))
        }
        parent.addView(container, LinearLayout.LayoutParams(-1, -2))

        // Top editorial header
        val header = ui.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(4), 0, ui.dp(12))
        }
        container.addView(header, LinearLayout.LayoutParams(-1, -2))
        ui.icon(header, "back", "Voltar à Estante", 44) { shelf() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = -ui.dp(10)
        }
        header.addView(
            edText(if (gallery) "Conta" else "CONTA", if (gallery) 26f else 22f, ui.text, serif = true).apply {
                letterSpacing = if (gallery) -0.01f else 0.04f
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(2) },
        )
        if (accounts.signedIn) {
            val topActionText = if (accounts.linked) "Sincronizar" else "Vincular"
            header.addView(
                edText(topActionText, 12.5f, ui.accent, medium = true).apply {
                    tag = "account-header-sync"
                    setPadding(ui.dp(10), ui.dp(8), ui.dp(2), ui.dp(8))
                    background = ui.ripple(Color.TRANSPARENT, 0)
                    isFocusable = true
                    setOnClickListener {
                        if (accounts.linked) accounts.sync() else accounts.link()
                    }
                },
                LinearLayout.LayoutParams(-2, -2),
            )
        }

        // Open Profile Spread (zero boxed card)
        if (accounts.signedIn) {
            mode = "login"
            form.remove("password")
            form.remove("invitation")
            form.remove("key")

            val spread = ui.row().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ui.dp(6), 0, ui.dp(20))
            }
            container.addView(spread, LinearLayout.LayoutParams(-1, -2))

            val ownInitial = ClubFormatting.monogram(accounts.username.ifBlank { accounts.email }, 1)
            val avHolder = AvatarView.addTo(
                spread,
                activity,
                ui,
                ownInitial,
                "",
                null,
                sizeDp = 56,
                textSizeSp = 22f,
                marginEndDp = 16,
                circular = true,
                highlight = true,
                preloadedBitmap = accounts.cachedOwnAvatar(),
            )
            avHolder.apply {
                tag = "account-avatar"
                isFocusable = true
                contentDescription = "Foto de perfil"
                setOnClickListener { openAvatarMenu() }
            }
            if (accounts.avatar.isNotBlank() && accounts.cachedOwnAvatar() == null) {
                accounts.loadOwnAvatar { bmp ->
                    if (bmp != null && !bmp.isRecycled && avHolder.childCount >= 2) {
                        val initialView = avHolder.getChildAt(0)
                        val imgView = avHolder.getChildAt(1) as? ImageView
                        imgView?.setImageBitmap(bmp)
                        imgView?.visibility = View.VISIBLE
                        initialView.visibility = View.INVISIBLE
                    }
                }
            }

            val infoCol = ui.column()
            spread.addView(infoCol, LinearLayout.LayoutParams(0, -2, 1f))

            val nameRow = ui.row().apply { gravity = Gravity.BOTTOM }
            infoCol.addView(nameRow, LinearLayout.LayoutParams(-1, -2))
            val primaryHandle = accounts.username.takeIf(String::isNotBlank)?.let { "@$it" } ?: accounts.email
            nameRow.addView(
                edText(primaryHandle, 21f, ui.text, serif = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(10) },
            )
            nameRow.addView(
                edText(if (accounts.username.isBlank()) "definir @" else "editar", 12f, ui.muted).apply {
                    tag = "account-edit-username"
                    setPadding(ui.dp(4), ui.dp(4), ui.dp(6), ui.dp(2))
                    background = ui.ripple(Color.TRANSPARENT, 0)
                    isFocusable = true
                    contentDescription = "Editar nome de usuário"
                    setOnClickListener { accounts.editUsername() }
                },
                LinearLayout.LayoutParams(-2, -2),
            )

            if (accounts.username.isNotBlank()) {
                infoCol.addView(
                    edText(accounts.email, 12f, ui.muted).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(3) },
                )
            }

            val syncState = accounts.syncStatus()
            val metaRow = ui.row().apply { gravity = Gravity.CENTER_VERTICAL }
            infoCol.addView(metaRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
            metaRow.addView(
                edText(if (accounts.avatar.isBlank()) "Adicionar foto" else "Alterar foto", 12.5f, ui.accent, medium = true).apply {
                    tag = "account-change-avatar"
                    setPadding(0, ui.dp(2), ui.dp(4), ui.dp(2))
                    background = ui.ripple(Color.TRANSPARENT, 0)
                    isFocusable = true
                    setOnClickListener { openAvatarMenu() }
                },
                LinearLayout.LayoutParams(-2, -2),
            )
            metaRow.addView(
                edText(" · ", 12f, ui.tint(ui.muted, 140)),
                LinearLayout.LayoutParams(-2, -2),
            )
            metaRow.addView(
                edText(
                    syncState.label,
                    12f,
                    if (syncState.isError) warnColor else ui.muted,
                    medium = syncState.isError,
                ).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )

            if (!accounts.linked) {
                ui.action(container, "Vincular minha Estante", true, accounts::link).apply {
                    (layoutParams as LinearLayout.LayoutParams).bottomMargin = ui.dp(12)
                }
            }
            val notice = accounts.status.trim()
            if (notice.isNotBlank()) {
                container.addView(
                    edText(notice, 12f, if (syncState.isError) warnColor else ui.muted).apply {
                        setLineSpacing(0f, 1.25f)
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(14) },
                )
            }
        } else {
            val offCol = ui.column().apply { setPadding(0, ui.dp(4), 0, ui.dp(18)) }
            container.addView(offCol, LinearLayout.LayoutParams(-1, -2))
            offCol.addView(
                edText("Estante offline", 20f, ui.text, serif = true),
                LinearLayout.LayoutParams(-1, -2),
            )
            offCol.addView(
                edText("Reabra o aplicativo para entrar em uma conta.", 12.5f, ui.muted),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) },
            )
        }

        addHairline(container)

        // Section 1: ESTANTE
        addSectionLabel(container, "Estante", topDp = 20)
        addHairline(container)
        if (accounts.signedIn && accounts.linked) {
            addRow(container, "Backups e restauração", showChevron = true) { accounts.backups() }
            addHairline(container)
        }
        addRow(container, "Exportar minha estante", showChevron = true, tagName = "account-export-shelf") {
            ShelfExportDialog(activity, ui).show()
        }
        addHairline(container)
        addRow(container, "Removidos da Estante", showChevron = true) { removed() }
        addHairline(container)
        if (accounts.signedIn && !accounts.admin && backup != null) {
            addRow(container, "Catálogo do servidor", showChevron = true) { backup.invoke() }
            addHairline(container)
        }

        // Section 2: PREFERÊNCIAS
        addSectionLabel(container, "Preferências", topDp = 24)
        addHairline(container)

        // Visual do app: inline editorial choice (Clássico / Galeria)
        val styleRow = ui.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(12), 0, ui.dp(12))
            minimumHeight = ui.dp(48)
        }
        container.addView(styleRow, LinearLayout.LayoutParams(-1, -2))
        styleRow.addView(
            edText("Visual do app", 14.5f, ui.text),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(12) },
        )
        fun addModeTab(label: String, enableGallery: Boolean, endMarginDp: Int) {
            val active = gallery == enableGallery
            val tabCol = ui.column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(4))
                background = ui.ripple(Color.TRANSPARENT, 0)
                isFocusable = true
                contentDescription = "Visual $label"
                setOnClickListener {
                    if (localSettings.galleryUiStyle() != enableGallery) {
                        localSettings.setGalleryUiStyle(enableGallery)
                        changed()
                    }
                }
            }
            tabCol.addView(
                edText(label, 13f, if (active) ui.accent else ui.muted, medium = active),
                LinearLayout.LayoutParams(-2, -2),
            )
            tabCol.addView(
                View(activity).apply {
                    setBackgroundColor(if (active) ui.accent else Color.TRANSPARENT)
                },
                LinearLayout.LayoutParams(-1, ui.dp(2).coerceAtLeast(2)).apply { topMargin = ui.dp(3) },
            )
            styleRow.addView(
                tabCol,
                LinearLayout.LayoutParams(-2, -2).apply {
                    if (endMarginDp > 0) marginEnd = ui.dp(endMarginDp)
                },
            )
        }
        addModeTab("Clássico", enableGallery = false, endMarginDp = 12)
        addModeTab("Galeria", enableGallery = true, endMarginDp = 0)
        addHairline(container)

        val iconEnabled = DynamicAppIcon.isEnabled(activity)
        addRow(
            container,
            "Ícone na cor do livro",
            trailing = if (iconEnabled) "Ativo" else "Desativado",
            trailingColor = if (iconEnabled) ui.accent else ui.muted,
        ) {
            val next = !DynamicAppIcon.isEnabled(activity)
            DynamicAppIcon.setEnabled(activity, next)
            Toast.makeText(
                activity,
                if (next) "O ícone mudará ao sair do app." else "Ícone padrão restaurado.",
                Toast.LENGTH_SHORT,
            ).show()
            changed()
        }
        addHairline(container)

        val reminderEnabled = br.com.viblio.reminder.ReadingReminder.isEnabled(activity)
        addRow(
            container,
            "Lembrete de leitura",
            trailing = if (reminderEnabled) br.com.viblio.reminder.ReadingReminder.label(activity) else "Desativado",
            trailingColor = if (reminderEnabled) ui.accent else ui.muted,
            tnum = true,
        ) {
            openReadingReminderDialog()
        }
        addHairline(container)

        if (accounts.signedIn) {
            val socialOn = br.com.viblio.reminder.SocialNotifier.isEnabled(activity)
            addRow(
                container,
                "Avisos sociais",
                trailing = if (socialOn) "Ativo" else "Desativado",
                trailingColor = if (socialOn) ui.accent else ui.muted,
            ) {
                val next = !br.com.viblio.reminder.SocialNotifier.isEnabled(activity)
                if (next && android.os.Build.VERSION.SDK_INT >= 33 &&
                    activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 945)
                }
                br.com.viblio.reminder.SocialNotifier.setEnabled(activity, next)
                Toast.makeText(
                    activity,
                    if (next) "Avisos sociais ativados." else "Avisos sociais desativados.",
                    Toast.LENGTH_SHORT,
                ).show()
                changed()
            }
            addHairline(container)
        }

        // Section 3: ADMINISTRAÇÃO (collapsible, borderless)
        if (accounts.signedIn && accounts.admin) {
            val adminHead = ui.row().apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ui.dp(24), 0, ui.dp(10))
                background = ui.ripple(Color.TRANSPARENT, 0)
                isFocusable = true
                contentDescription = if (adminExpanded) "Recolher administração" else "Expandir administração"
                setOnClickListener {
                    adminExpanded = !adminExpanded
                    changed()
                }
            }
            container.addView(adminHead, LinearLayout.LayoutParams(-1, -2))
            adminHead.addView(
                edText("ADMINISTRAÇÃO", 10.5f, if (adminExpanded) ui.accent else ui.muted, medium = true).apply {
                    letterSpacing = 0.12f
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            adminHead.addView(
                edText(if (adminExpanded) "▴" else "▾", 13f, ui.muted),
                LinearLayout.LayoutParams(-2, -2),
            )
            if (adminExpanded) {
                addHairline(container)
                addRow(container, "Gerar convite", showChevron = true) { accounts.createInvitation() }
                addHairline(container)
                addRow(container, "Gerenciar convites", showChevron = true) { accounts.manageInvitations() }
                addHairline(container)
                addRow(container, "Recuperar acesso", showChevron = true) { accounts.recoverUser() }
                addHairline(container)
                if (backup != null) {
                    addRow(container, "Importar / exportar e catálogo", showChevron = true) { backup.invoke() }
                    addHairline(container)
                }
            } else {
                addHairline(container)
            }
        }

        // Colophon Footer
        val version = br.com.viblio.account.AppUpdateChecker.currentVersion(activity)
        val footer = ui.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(22), 0, ui.dp(10))
        }
        container.addView(footer, LinearLayout.LayoutParams(-1, -2))
        if (accounts.signedIn) {
            footer.addView(
                edText("Sair da conta", 13f, dangerColor, medium = true).apply {
                    tag = "account-logout"
                    setPadding(0, ui.dp(8), ui.dp(12), ui.dp(8))
                    background = ui.ripple(Color.TRANSPARENT, 0)
                    isFocusable = true
                    setOnClickListener { accounts.logout() }
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }
        val verSpan = SpannableStringBuilder("Viblio ${version.versionName} · ").apply {
            setSpan(ForegroundColorSpan(ui.muted), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val start = length
            append("Atualizar")
            setSpan(ForegroundColorSpan(ui.accent), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        footer.addView(
            TextView(activity).apply {
                tag = "account-app-version"
                text = verSpan
                textSize = 12f
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                setPadding(ui.dp(6), ui.dp(8), 0, ui.dp(8))
                background = ui.ripple(Color.TRANSPARENT, 0)
                isFocusable = true
                contentDescription = "Viblio ${version.versionName} (${version.versionCode}), verificar atualização"
                setOnClickListener { checkForUpdate(version) }
            },
            LinearLayout.LayoutParams(-2, -2),
        )
    }

    private fun renderLoginScreen(parent: LinearLayout, offline: (() -> Unit)?) {
        val brand = ui.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, ui.dp(28), 0, ui.dp(24))
        }
        parent.addView(brand)
        brand.addView(
            ImageView(activity).apply {
                setImageDrawable(ViblioBookMarkDrawable(ui.accent, Color.WHITE))
                contentDescription = "Viblio"
            },
            LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)).apply { marginEnd = ui.dp(14) },
        )
        val name = ui.column()
        brand.addView(name)
        ui.label(name, "Viblio", 34, bold = true).typeface = Typeface.create("serif", Typeface.BOLD)
        ui.label(name, "Sua estante, do seu jeito", 13, ui.muted)

        val card = ui.column().apply {
            setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(18))
            background = ui.outlined(
                if (ui.rectilinear) ui.surface else 0xff141719.toInt(),
                if (ui.rectilinear) ui.lineColor else 0xff303639.toInt(),
                24,
            )
        }
        parent.addView(card)

        ui.label(
            card,
            when (mode) {
                "create" -> "Criar conta por convite"
                "recover" -> "Recuperar acesso"
                else -> "Sua próxima leitura começa aqui"
            },
            24,
            bold = true,
        )
        ui.label(
            card,
            when (mode) {
                "create" -> "Use o convite recebido para criar sua Estante privada."
                "recover" -> "Vamos recuperar o acesso à sua Estante."
                else -> "Entre para guardar seus livros, notas e leituras entre aparelhos."
            },
            12,
            ui.muted,
        )
        fun field(key: String, label: String, password: Boolean = false, default: String = "") {
            ui.label(card, label, 12, ui.muted).apply { setPadding(0, ui.dp(12), 0, ui.dp(5)) }
            val input = EditText(activity).apply {
                hint = label
                setText(form[key] ?: default)
                textSize = 14f
                setTextColor(ui.text)
                setHintTextColor(ui.muted)
                inputType = InputType.TYPE_CLASS_TEXT or when {
                    password -> InputType.TYPE_TEXT_VARIATION_PASSWORD
                    key == "email" && mode == "create" -> InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    key == "server" -> InputType.TYPE_TEXT_VARIATION_URI
                    else -> InputType.TYPE_TEXT_VARIATION_NORMAL
                }
                isSingleLine = true
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                background = ui.outlined(0x55151515)
            }
            if (password) input.transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
            input.filters = arrayOf(
                android.text.InputFilter.LengthFilter(
                    when (key) {
                        "password" -> 128
                        "username" -> 32
                        "email" -> 254
                        "server" -> 2048
                        else -> 512
                    },
                ),
            )
            if (!form.containsKey(key)) form[key] = default
            input.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    form[key] = s.toString()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
            if (password && key == "password") {
                val row = ui.row().apply {
                    background = if (ui.rectilinear) ui.outlined(ui.surface) else ui.outlined(0xff1e2225.toInt(), 0xff3a4145.toInt(), 12)
                }
                input.background = null
                row.addView(input, LinearLayout.LayoutParams(0, ui.dp(54), 1f))
                ui.action(row, "Mostrar") {
                    val showing = input.transformationMethod !is android.text.method.PasswordTransformationMethod
                    input.transformationMethod = if (showing) android.text.method.PasswordTransformationMethod.getInstance() else null
                    input.setSelection(input.text.length)
                    (row.getChildAt(1) as TextView).apply {
                        text = if (showing) "Mostrar" else "Ocultar"
                        contentDescription = if (showing) "Mostrar senha" else "Ocultar senha"
                    }
                }.apply {
                    background = null
                    layoutParams = LinearLayout.LayoutParams(ui.dp(76), ui.dp(54))
                    contentDescription = "Mostrar senha"
                }
                card.addView(row)
            } else {
                card.addView(input, LinearLayout.LayoutParams(-1, ui.dp(54)))
            }
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                input.setAutofillHints(
                    when (key) {
                        "password" -> if (mode == "login") View.AUTOFILL_HINT_PASSWORD else "newPassword"
                        "email" -> if (mode == "create") View.AUTOFILL_HINT_EMAIL_ADDRESS else View.AUTOFILL_HINT_USERNAME
                        "username" -> "newUsername"
                        else -> ""
                    },
                )
            }
        }
        if (accounts.defaultAddress.isNotBlank()) form["server"] = accounts.defaultAddress
        else if (!form.containsKey("server")) form["server"] = accounts.address
        val manualServer = accounts.defaultAddress.isBlank() || form["server"] != accounts.defaultAddress
        if (manualServer) {
            if (form["server"].isNullOrBlank() || serverExpanded) field("server", "Endereço do servidor", default = accounts.address)
            else ui.action(card, "Servidor · ${runCatching { android.net.Uri.parse(form["server"]).host }.getOrNull().orEmpty()} ▾") {
                serverExpanded = true
                changed()
            }.apply {
                background = null
                gravity = Gravity.START
                setTextColor(ui.muted)
            }
        }
        if (mode == "create") {
            field("username", "Nome de usuário")
            field("email", "E-mail")
        } else if (mode == "login") {
            field("email", "Usuário ou e-mail")
        }
        field("password", if (mode == "login") "Senha" else "Senha (mínimo 12 caracteres)", password = true)
        if (mode == "create") {
            field("invitation", "Convite", password = true)
            if (manualServer) {
                ui.action(card, if (bootstrapExpanded) "Configuração da primeira conta ▴" else "Configurar primeira conta ▾") {
                    bootstrapExpanded = !bootstrapExpanded
                    changed()
                }.apply {
                    background = null
                    setTextColor(ui.muted)
                }
            }
            if (bootstrapExpanded) {
                ui.label(card, "Somente o dono de um servidor ainda sem contas precisa da chave da instalação.", 12, ui.muted)
                field("key", "Chave da instalação (somente primeira conta)", password = true)
            }
        }
        if (mode == "recover") {
            field("invitation", "Código de recuperação", password = true)
            ui.label(card, "Peça ao administrador um código de uso único. Não depende de e-mail automático.", 12, ui.muted)
        }
        accounts.status.takeIf(String::isNotBlank)?.let {
            ui.label(card, it, 12, ui.muted).apply { setPadding(0, ui.dp(12), 0, 0) }
        }
        ui.action(
            card,
            when (mode) {
                "create" -> "Criar conta"
                "recover" -> "Definir nova senha"
                else -> "Entrar"
            },
            true,
        ) {
            val password = form["password"].orEmpty()
            if (password.length < 12) {
                Toast.makeText(activity, "Use pelo menos 12 caracteres na senha.", Toast.LENGTH_LONG).show()
                return@action
            }
            val code = form["invitation"].orEmpty().substringAfter("Convite:", form["invitation"].orEmpty()).substringBefore('\n').trim()
            val username = form["username"].orEmpty().trim().lowercase(Locale.ROOT)
            if (mode == "create" && !username.matches(Regex("[a-z0-9][a-z0-9_.]{2,31}"))) {
                Toast.makeText(activity, "Escolha um nome com 3 a 32 letras, números, ponto ou sublinhado.", Toast.LENGTH_LONG).show()
                return@action
            }
            accounts.authenticate(form["server"].orEmpty().trim(), form["email"].orEmpty(), password, mode, code, form["key"].orEmpty().trim(), username)
        }
        if (mode != "create") {
            ui.action(card, "Criar conta por convite") {
                mode = "create"
                changed()
            }.apply { background = ui.outlined(0xff141719.toInt(), 0xff3a4145.toInt(), 16) }
        }
        if (mode != "recover") {
            ui.action(card, "Esqueci minha senha") {
                mode = "recover"
                changed()
            }.apply {
                background = null
                setTextColor(ui.muted)
            }
        }
        if (mode != "login") {
            ui.action(card, "Já tenho conta · Entrar") {
                mode = "login"
                changed()
            }
        }

        offline?.let {
            ui.action(parent, "Usar Estante offline", onClick = it).apply {
                background = null
                setTextColor(ui.muted)
                (layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(14)
            }
        }
        ui.label(parent, "Livros · Mangás · Quadrinhos", 11, ui.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(12), 0, ui.dp(20))
        }
    }

    fun onReminderPermissionResult(granted: Boolean) {
        if (!pendingReminderPicker) return
        pendingReminderPicker = false
        if (!granted) {
            Toast.makeText(activity, "Ative as notificações nas configurações do aparelho para receber o lembrete.", Toast.LENGTH_LONG).show()
            return
        }
        showReminderTimePicker()
    }

    private fun showReminderTimePicker() {
        val curH = br.com.viblio.reminder.ReadingReminder.hour(activity)
        val curM = br.com.viblio.reminder.ReadingReminder.minute(activity)
        android.app.TimePickerDialog(
            activity,
            { _, h, m ->
                br.com.viblio.reminder.ReadingReminder.enable(activity, h, m)
                Toast.makeText(activity, "Lembrete diário ativado para ${br.com.viblio.reminder.ReadingReminder.label(activity)}.", Toast.LENGTH_SHORT).show()
                changed()
            },
            curH,
            curM,
            true,
        ).show()
    }

    private fun openReadingReminderDialog() {
        val enabled = br.com.viblio.reminder.ReadingReminder.isEnabled(activity)
        fun pickTime() {
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                pendingReminderPicker = true
                activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 935)
                return
            }
            showReminderTimePicker()
        }
        val msg = if (enabled) {
            "Ativo às ${br.com.viblio.reminder.ReadingReminder.label(activity)}. Só avisa nos dias em que você ainda não leu."
        } else {
            "Receba um aviso diário discreto apenas nos dias em que ainda não registrou leitura."
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Lembrete diário de leitura")
            .setMessage(msg)
            .setPositiveButton(if (enabled) "Mudar horário" else "Escolher horário") { _, _ -> pickTime() }
            .setNegativeButton("Fechar", null)
        if (enabled) {
            dialog.setNeutralButton("Desativar") { _, _ ->
                br.com.viblio.reminder.ReadingReminder.disable(activity)
                Toast.makeText(activity, "Lembrete desativado.", Toast.LENGTH_SHORT).show()
                changed()
            }
        }
        dialog.show()
    }

    @Volatile
    private var checkingUpdate = false

    private fun checkForUpdate(version: br.com.viblio.account.AppVersionInfo) {
        if (checkingUpdate) return
        checkingUpdate = true
        Toast.makeText(activity, "Verificando atualizações…", Toast.LENGTH_SHORT).show()
        java.util.concurrent.Executors.newSingleThreadExecutor().let { exec ->
            exec.execute {
                val result = runCatching { br.com.viblio.account.AppUpdateChecker.fetchLatestNewer(version.versionName) }
                exec.shutdown()
                activity.runOnUiThread {
                    checkingUpdate = false
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    result.fold({ release ->
                        br.com.viblio.account.AppUpdateChecker.recordCheckResult(activity, release)
                        if (release == null) {
                            Toast.makeText(activity, "Você já está na versão mais recente (${version.versionName}).", Toast.LENGTH_LONG).show()
                        } else {
                            AlertDialog.Builder(activity)
                                .setTitle("Nova versão ${release.version}")
                                .setMessage("Versão atual: ${version.versionName}. Baixar e instalar a ${release.version}?")
                                .setPositiveButton("Atualizar") { _, _ ->
                                    val installer = onInstallUpdate
                                    if (installer != null) {
                                        installer(release)
                                    } else if (br.com.viblio.account.AppUpdateChecker.isAllowedApkUrl(release.apkUrl)) {
                                        runCatching {
                                            activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(release.apkUrl)))
                                        }.onFailure {
                                            Toast.makeText(activity, "Não foi possível abrir o navegador.", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                                .setNegativeButton("Agora não", null)
                                .show()
                        }
                    }, { err ->
                        Toast.makeText(activity, err.message ?: "Não foi possível verificar atualizações.", Toast.LENGTH_LONG).show()
                    })
                }
            }
        }
    }

    private fun removed() {
        val repo = LibraryRepository(activity)
        val titles = repo.collections(true).filter { it.archived }
        val books = repo.books(true).filter { it.archived }
        repo.close()
        val rows = titles.map { Triple(it.id, it.title + " · título", true) } +
            books.map { Triple(it.id, it.title + (it.sequenceNumber?.let { n -> " · volume $n" } ?: ""), false) }
        if (rows.isEmpty()) {
            Toast.makeText(activity, "Nenhum item removido neste perfil.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Removidos · nota e histórico preservados")
            .setItems(rows.map { it.second }.toTypedArray()) { _, index ->
                val row = rows[index]
                AlertDialog.Builder(activity)
                    .setTitle(row.second)
                    .setItems(arrayOf("Restaurar na Estante", "Ver nota e histórico", "Excluir meus dados definitivamente")) { _, choice ->
                        if (choice == 1) {
                            val local = LibraryRepository(activity)
                            val ids = if (row.third) local.books(true).filter { it.collectionId == row.first }.map { it.id } else listOf(row.first)
                            val records = local.sessions().filter { it.bookId in ids }
                            val days = local.dates().filter { it.bookId in ids }
                            val rating = if (row.third) local.collections(true).firstOrNull { it.id == row.first }?.rating else local.book(row.first)?.rating
                            val text = "Nota: ${rating ?: "sem nota"}\n${records.size} sessões · ${days.size} datas\n\n" + days.take(100).joinToString("\n") { it.day }
                            local.close()
                            AlertDialog.Builder(activity).setTitle("Seu histórico").setMessage(text).setPositiveButton("Fechar", null).show()
                        } else if (choice == 0) {
                            changeRemoved(row.first, row.third, false)
                        } else {
                            AlertDialog.Builder(activity)
                                .setTitle("Excluir seus dados?")
                                .setMessage("Nota, progresso e histórico serão apagados deste acervo. A exclusão será sincronizada. Backups anteriores podem conter versões antigas. O catálogo e outras contas permanecem intactos.")
                                .setPositiveButton("Excluir meus dados") { _, _ -> changeRemoved(row.first, row.third, true) }
                                .setNegativeButton("Cancelar", null)
                                .show()
                        }
                    }
                    .setNegativeButton("Fechar", null)
                    .show()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun changeRemoved(id: String, collection: Boolean, delete: Boolean) {
        val repo = LibraryRepository(activity)
        val result = runCatching {
            if (delete) {
                if (collection) repo.deleteCollection(id) else repo.delete(id)
            } else {
                repo.archive(id, collection, removed = false)
            }
        }
        repo.close()
        result.fold({
            accounts.localChanged()
            changed()
            Toast.makeText(activity, if (delete) "Seus dados foram excluídos deste acervo." else "Item restaurado na Estante.", Toast.LENGTH_LONG).show()
        }, {
            Toast.makeText(activity, it.message, Toast.LENGTH_LONG).show()
        })
    }

    private fun openAvatarMenu() {
        val pickFromGallery = {
            if (!GalleryPicker.pickImage(activity, 950)) {
                Toast.makeText(activity, "Não foi possível abrir a galeria.", Toast.LENGTH_SHORT).show()
            }
        }
        if (accounts.avatar.isBlank()) {
            pickFromGallery()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Foto de perfil")
            .setItems(arrayOf("Escolher da galeria", "Remover foto")) { _, idx ->
                if (idx == 0) {
                    pickFromGallery()
                } else {
                    AlertDialog.Builder(activity)
                        .setTitle("Remover foto de perfil?")
                        .setPositiveButton("Remover") { _, _ -> accounts.deleteAvatar() }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
