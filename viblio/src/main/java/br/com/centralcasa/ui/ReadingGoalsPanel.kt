package br.com.centralcasa.ui

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import br.com.centralcasa.books.*
import br.com.centralcasa.data.LocalSettings
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale

/** Private, profile-scoped goals. The entire section collapses to one row. */
class ReadingGoalsPanel(private val activity:Activity,private val ui:DisplayUi,private val repo:LibraryRepository,private val changed:()->Unit) {
    private val profile=LibraryProfiles.settings(activity)
    private val store=ReadingGoalStore(activity)
    private val images=BookImages(activity)
    private val dialogs=mutableSetOf<Dialog>()
    private val openGoals=mutableSetOf<String>()
    private val shownCredits=mutableMapOf<String,Int>()
    private var closed=false
    val isEditing get()=dialogs.any {it.isShowing}
    private val numbers=NumberFormat.getIntegerInstance(Locale("pt","BR"))
    var onRedeemPurchaseWithWishlist:((ReadingGoalStore.Entry,ReadingGoal,GoalProgress)->Unit)?=null
    var onPickBookFromShelfForPurchase:((entryId:String,goalName:String,cycleId:String?)->Unit)?=null
    private fun isGalleryMode()=ui.rectilinear && LocalSettings(activity).galleryUiStyle()
    private fun valid()=!closed && LibraryProfiles.settings(activity)==profile
    private fun tracked(dialog:AlertDialog):AlertDialog {dialogs.add(dialog);dialog.setOnDismissListener {dialogs.remove(dialog)};dialog.show();dialog.window?.setBackgroundDrawable(ui.shape(ui.surface,0));return dialog}
    fun close(){closed=true;dialogs.toList().forEach {it.dismiss()};dialogs.clear()}
    private fun mutate(action:()->Unit){if(!valid())return;try {action();changed()}catch(e:Exception){Toast.makeText(activity,e.message ?: "Não foi possível salvar a meta.",Toast.LENGTH_LONG).show()}}
    private fun line(parent:LinearLayout){parent.addView(View(activity).apply {setBackgroundColor(ui.lineColor)},LinearLayout.LayoutParams(-1,ui.dp(1)).apply {topMargin=ui.dp(10);bottomMargin=ui.dp(10)})}
    private fun title(parent:LinearLayout,value:String,size:Int=21,color:Int=ui.text)=ui.label(parent,value,size,color).apply {typeface=Typeface.create("serif",Typeface.NORMAL);includeFontPadding=true}
    private fun gText(value:CharSequence,sp:Float,color:Int,serif:Boolean=false,medium:Boolean=false)=TextView(activity).apply {
        text=value;textSize=sp;setTextColor(color);includeFontPadding=false
        typeface=when {
            serif -> Typeface.create("serif",Typeface.NORMAL)
            medium -> Typeface.create("sans-serif-medium",Typeface.NORMAL)
            else -> Typeface.create("sans-serif",Typeface.NORMAL)
        }
    }
    private fun defaultName(metric:GoalMetric)=when(metric){GoalMetric.PAGES->"Páginas lidas";GoalMetric.BOOKS->"Livros concluídos";GoalMetric.PURCHASE->"Próxima compra"}
    private fun kindName(kind:String)=mapOf("book" to "Livros","manga" to "Mangás","comic" to "Quadrinhos","all" to "Todos").getValue(kind)
    fun openCreateDialog(defaultMetric:GoalMetric?=null){edit(null,defaultMetric)}

    /** Centered editorial Galeria modal matching BookInfoDialog and Goal Config. */
    private fun showGalleryModal(
        heading:String,
        trailingLabel:String?=null,
        onTrailing:((Dialog)->Unit)?=null,
        build:(LinearLayout,Dialog)->Unit,
    ):Dialog {
        val dialog=Dialog(activity)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val radiusPx=ui.dp(24).toFloat()
        val strokePx=ui.dp(1).coerceAtLeast(1).toFloat()
        val cardBg=object:Drawable() {
            private val fillPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=ui.surface}
            private val glowPaint=Paint(Paint.ANTI_ALIAS_FLAG)
            private val borderPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style=Paint.Style.STROKE;strokeWidth=strokePx;color=ui.galleryHairline(145)
            }
            private val clipPath=Path();private val rect=RectF();private var lastW=0;private var lastH=0
            override fun draw(canvas:Canvas){
                val b=bounds;val w=b.width();val h=b.height()
                if(w<=0 || h<=0)return
                rect.set(b.left.toFloat(),b.top.toFloat(),b.right.toFloat(),b.bottom.toFloat())
                if(w!=lastW || h!=lastH){
                    lastW=w;lastH=h;clipPath.reset();clipPath.addRoundRect(rect,radiusPx,radiusPx,Path.Direction.CW)
                    val cx=b.left+w*0.5f;val top=b.top.toFloat();val r=(w*0.72f).coerceAtLeast(ui.dp(180).toFloat())
                    glowPaint.shader=RadialGradient(cx,top,r,intArrayOf(ui.tint(ui.accent,46),ui.tint(ui.accent,16),Color.TRANSPARENT),floatArrayOf(0f,0.52f,1f),Shader.TileMode.CLAMP)
                }
                canvas.save();canvas.clipPath(clipPath)
                canvas.drawRect(rect,fillPaint)
                canvas.drawRect(rect.left,rect.top,rect.right,(rect.top+ui.dp(200)).coerceAtMost(rect.bottom),glowPaint)
                canvas.restore()
                val half=strokePx*0.5f;rect.inset(half,half)
                canvas.drawRoundRect(rect,radiusPx,radiusPx,borderPaint)
            }
            override fun setAlpha(alpha:Int){}
            override fun setColorFilter(colorFilter:ColorFilter?){}
            @Deprecated("Deprecated in Java")
            override fun getOpacity()=PixelFormat.TRANSLUCENT
        }
        val outer=FrameLayout(activity).apply {setPadding(ui.dp(14),ui.dp(20),ui.dp(14),ui.dp(20))}
        val card=ui.column().apply {background=cardBg;setPadding(ui.dp(20),ui.dp(14),ui.dp(20),ui.dp(20))}
        val topBar=ui.row().apply {gravity=Gravity.CENTER_VERTICAL}
        card.addView(topBar,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
        topBar.addView(
            gText(heading,20f,ui.text,serif=true).apply {maxLines=1;ellipsize=TextUtils.TruncateAt.END},
            LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=ui.dp(8)},
        )
        if(!trailingLabel.isNullOrBlank() && onTrailing!=null){
            topBar.addView(
                gText(trailingLabel,11.5f,ui.accent,medium=true).apply {
                    gravity=Gravity.CENTER;setPadding(ui.dp(11),ui.dp(6),ui.dp(11),ui.dp(6))
                    background=ui.pillRipple(ui.activeSurface,16,ui.galleryHairline(140));isFocusable=true
                    setOnClickListener {onTrailing(dialog)}
                },
                LinearLayout.LayoutParams(-2,-2).apply {marginEnd=ui.dp(6)},
            )
        }
        topBar.addView(
            gText("×",22f,ui.muted).apply {
                gravity=Gravity.CENTER;contentDescription="Fechar";isFocusable=true
                background=ui.pillRipple(Color.TRANSPARENT,18)
                setOnClickListener {dialog.dismiss()}
            },
            LinearLayout.LayoutParams(ui.dp(34),ui.dp(34)),
        )
        val content=ui.column()
        val scroll=ScrollView(activity).apply {isVerticalScrollBarEnabled=false;addView(content,FrameLayout.LayoutParams(-1,-2))}
        card.addView(scroll,LinearLayout.LayoutParams(-1,-2))
        outer.addView(card,FrameLayout.LayoutParams(-1,-2))
        build(content,dialog)
        dialog.setContentView(outer)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setDimAmount(0.64f)
        }
        dialogs.add(dialog)
        dialog.setOnDismissListener {dialogs.remove(dialog)}
        dialog.show()
        return dialog
    }

    fun openGoalDetailDialog(entry:ReadingGoalStore.Entry){
        if(!valid())return
        val goal=entry.goal ?: return
        if(isGalleryMode() && goal.metric==GoalMetric.PURCHASE){
            openPurchaseGalleryModal(entry.id)
            return
        }
        openGoals.add(goal.id)
        val body=ui.column().apply {setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12))}
        renderEntries(body,listOf(entry))
        var dlg:AlertDialog?=null
        dlg=tracked(AlertDialog.Builder(activity)
            .setView(ScrollView(activity).apply {addView(body)})
            .setPositiveButton("Fechar",null)
            .setNeutralButton("Editar"){_,_->dlg?.dismiss();edit(entry)}
            .create())
    }
    fun openAllGoalsDialog(){
        if(!valid())return
        val entries=store.entries()
        val body=ui.column().apply {setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12))}
        if(entries.isEmpty()) ui.label(body,"Nenhuma meta cadastrada.",12,ui.muted)
        else renderEntries(body,entries)
        var dlg:AlertDialog?=null
        dlg=tracked(AlertDialog.Builder(activity)
            .setTitle("Todas as metas")
            .setView(ScrollView(activity).apply {addView(body)})
            .setPositiveButton("Fechar",null)
            .setNeutralButton("+ Nova meta"){_,_->dlg?.dismiss();edit(null)}
            .create())
    }
    fun renderEmbedded(parent:LinearLayout){
        if(!valid())return
        val section=ui.column().apply {tag="reading-goals-embedded";setPadding(ui.dp(12),ui.dp(10),ui.dp(12),ui.dp(10));background=ui.outlined(ui.surface,ui.lineColor,0)}
        parent.addView(section,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
        val entries=store.entries()
        val heading=ui.row().apply {gravity=Gravity.CENTER_VERTICAL}
        section.addView(heading,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=if(entries.isEmpty())ui.dp(4) else ui.dp(8)})
        ui.label(heading,if(entries.isEmpty())"METAS DE LEITURA" else "SUAS METAS (${entries.size})",10,ui.muted).apply {
            letterSpacing=.09f
            layoutParams=LinearLayout.LayoutParams(0,-2,1f)
        }
        TextView(activity).apply {
            tag="goal-create"
            text="+ Meta"
            textSize=11f
            setTextColor(ui.accent)
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            background=ui.outlined(ui.activeSurface,ui.lineColor,0)
            setPadding(ui.dp(9),ui.dp(5),ui.dp(9),ui.dp(5))
            setOnClickListener {edit(null)}
        }.also {heading.addView(it,LinearLayout.LayoutParams(-2,-2))}
        if(entries.isEmpty()){
            ui.label(section,"Nenhuma meta criada. Crie metas de livros, páginas ou compra (3:1) ou use apenas a lista mensal abaixo.",11,ui.muted).apply {
                (layoutParams as LinearLayout.LayoutParams).bottomMargin=0
            }
            return
        }
        renderEntries(section,entries)
    }
    fun render(parent:LinearLayout){
        if(!valid())return
        val section=ui.column().apply {tag="reading-goals";setPadding(ui.dp(20),0,ui.dp(20),ui.dp(12));setBackgroundColor(ui.surface)};parent.addView(section)
        val heading=ui.row().apply {tag="reading-goals-toggle";isFocusable=true;contentDescription="Metas";isSelected=store.expanded();minimumHeight=ui.dp(44);setOnClickListener {store.expanded(!store.expanded());changed()}};section.addView(heading)
        ui.label(heading,"METAS",11,ui.muted).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
        if(store.count()>0)ui.label(heading,"${store.count()}",11,ui.muted).layoutParams=LinearLayout.LayoutParams(-2,-2)
        ui.icon(heading,"plus","Criar meta",36){edit(null)}.apply {tag="goal-create";setPadding(ui.dp(8),ui.dp(8),ui.dp(8),ui.dp(8))}
        ui.icon(heading,if(store.expanded())"down" else "chevron","Expandir ou recolher metas",36){store.expanded(!store.expanded());changed()}.setPadding(ui.dp(8),ui.dp(8),ui.dp(8),ui.dp(8))
        if(!store.expanded())return
        val entries=store.entries()
        if(entries.isEmpty()){ui.action(section,"Definir meta"){edit(null)};return}
        renderEntries(section,entries)
    }
    private fun renderEntries(section:LinearLayout,entries:List<ReadingGoalStore.Entry>){
        val books=repo.books(true);val sessions=repo.sessions();val now=System.currentTimeMillis()
        entries.forEachIndexed {index,entry->
            val goal=entry.goal
            if(goal==null){ui.label(section,"Meta indisponível",14,ui.muted);ui.action(section,"Remover"){remove(entry)};return@forEachIndexed}
            val progress=ReadingGoals.progress(goal,books,sessions,now)
            if(index>0)line(section)
            val card=ui.column().apply {tag="goal:${goal.id}"};section.addView(card,LinearLayout.LayoutParams(-1,-2))
            val row=ui.row();card.addView(row)
            ui.label(row,goal.name.uppercase(Locale("pt","BR")),11,ui.muted).apply {letterSpacing=.06f;maxLines=2;layoutParams=LinearLayout.LayoutParams(0,-2,1f)}
            ui.label(row,progress.label,10,ui.muted).apply {maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;maxWidth=ui.dp(120);layoutParams=LinearLayout.LayoutParams(-2,-2)}
            ui.icon(row,"edit","Editar meta ${goal.name}",32){edit(entry)}.apply {tag="goal-edit:${goal.id}";setPadding(ui.dp(8),ui.dp(8),ui.dp(8),ui.dp(8))}
            var detailsHost=card
            when(goal.metric){
                GoalMetric.BOOKS->{
                    val counters=ui.row();card.addView(counters)
                    val circle=android.widget.FrameLayout(activity)
                    counters.addView(circle,LinearLayout.LayoutParams(ui.dp(88),ui.dp(88)).apply {marginEnd=ui.dp(14)})
                    circle.addView(object:View(activity){val paint=Paint(Paint.ANTI_ALIAS_FLAG);override fun onDraw(canvas:Canvas){val inset=ui.dp(3).toFloat();paint.style=Paint.Style.STROKE;paint.strokeWidth=ui.dp(1).coerceAtLeast(1).toFloat();paint.color=ui.lineColor;canvas.drawOval(inset,inset,width-inset,height-inset,paint);paint.color=ui.accent;canvas.drawArc(inset,inset,width-inset,height-inset,-90f,360f*(progress.value.toFloat()/goal.target).coerceIn(0f,1f),false,paint)}},android.widget.FrameLayout.LayoutParams(-1,-1))
                    val center=ui.column().apply {gravity=Gravity.CENTER};circle.addView(center,android.widget.FrameLayout.LayoutParams(-1,-1))
                    title(center,numbers.format(progress.value),if(progress.value<1000)44 else 31,ui.accent).apply {tag="goal-count:${goal.id}";gravity=Gravity.CENTER;layoutParams=LinearLayout.LayoutParams(-1,-2)}
                    ui.label(center,"de ${numbers.format(goal.target)} ${if(goal.kind=="book")"livros" else "volumes"}",10,ui.muted).gravity=Gravity.CENTER
                    val remaining=ui.column();counters.addView(remaining,LinearLayout.LayoutParams(0,-2,1f))
                    title(remaining,numbers.format(progress.remaining(goal)),38,ui.accent)
                    ui.label(remaining,if(progress.remaining(goal)==0L)"Meta concluída" else if(progress.remaining(goal)==1L)"leitura restante" else "leituras restantes",10,ui.muted)
                    detailsHost=remaining
                }
                GoalMetric.PAGES->{
                    val digits=ui.row().apply {tag="goal-count:${goal.id}";contentDescription="${progress.value} de ${goal.target} páginas"};card.addView(digits)
                    val value=progress.value.toString().padStart(goal.target.toString().length,'0')
                    value.forEach {digit->
                        val cell=FrameLayout(activity).apply {background=ui.shape(ui.activeSurface,0)}
                        digits.addView(cell,LinearLayout.LayoutParams(ui.dp(if(value.length>7)22 else 36),ui.dp(40)).apply {marginEnd=ui.dp(4)})
                        cell.addView(TextView(activity).apply {text=digit.toString();textSize=if(value.length>7)23f else 28f;typeface=Typeface.create("serif",Typeface.NORMAL);setTextColor(ui.accent);gravity=Gravity.CENTER;includeFontPadding=false},FrameLayout.LayoutParams(-1,-1))
                        cell.addView(View(activity).apply {setBackgroundColor(ui.lineColor);alpha=.35f},FrameLayout.LayoutParams(-1,ui.dp(1).coerceAtLeast(1),Gravity.CENTER))
                    }
                    val targetRow=ui.row();card.addView(targetRow,LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(6)})
                    ui.label(targetRow,"Meta de ${numbers.format(goal.target)} páginas",10,ui.muted).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
                    ui.label(targetRow,"${(progress.value*100/goal.target).coerceAtMost(100)}%",10,ui.muted).layoutParams=LinearLayout.LayoutParams(-2,-2)
                    detailsHost=ui.row();card.addView(detailsHost)
                    ui.label(detailsHost,if(progress.remaining(goal)==0L)"Meta concluída" else if(progress.remaining(goal)==1L)"Falta 1 página" else "Faltam ${numbers.format(progress.remaining(goal))} páginas",10,ui.muted).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
                }
                GoalMetric.PURCHASE->{detailsHost=purchase(card,entry,goal,progress)}
            }
            ui.action(detailsHost,if(goal.metric==GoalMetric.PURCHASE)"Ver ciclo ›" else if(goal.metric==GoalMetric.PAGES)"Ver leituras ›" else "Ver livros ›"){
                if(!openGoals.add(goal.id))openGoals.remove(goal.id);changed()
            }.apply {tag="goal-details:${goal.id}";background=null;setTextColor(ui.accent);gravity=Gravity.START;minHeight=ui.dp(32);textSize=11f;setPadding(0,0,0,0);layoutParams=LinearLayout.LayoutParams(-2,ui.dp(32))}
            if(goal.id in openGoals){
                line(card)
                val credits=if(goal.metric==GoalMetric.PURCHASE)progress.credits.take(goal.target)else progress.credits
                if(credits.isEmpty())ui.label(card,"Nenhuma leitura contabilizada",12,ui.muted)
                val shown=shownCredits[goal.id] ?: 10
                credits.take(shown).forEach {credit->creditRow(card,credit,goal.metric==GoalMetric.PAGES,sessions,goal,entry)}
                if(credits.size>shown)ui.action(card,"Ver mais livros"){shownCredits[goal.id]=shown+10;changed()}
                if(goal.metric==GoalMetric.PURCHASE){
                    title(card,"Histórico de ciclos",17)
                    if(goal.cycles.isEmpty())ui.label(card,"Nenhuma compra registrada",11,ui.muted)
                    goal.cycles.asReversed().forEachIndexed {index,cycle->
                        val bought=if(cycle.purchased.isNotEmpty()) cycle.purchased.joinToString(", ") else if(cycle.reward==1)"1 livro comprado" else "${cycle.reward} livros comprados"
                        ui.action(card,"Ciclo ${goal.cycles.size-index} · $bought · ${ReadingDays.label(ReadingDays.at(cycle.at))}"){
                            val body=ui.column().apply {setPadding(ui.dp(20),ui.dp(10),ui.dp(20),ui.dp(10))}
                            if(cycle.purchased.isNotEmpty()){
                                ui.label(body,"Comprado: ${cycle.purchased.joinToString(", ")}",13,ui.accent,bold=true)
                            }
                            cycle.books.forEach {creditRow(body,it,false,emptyList())}
                            tracked(AlertDialog.Builder(activity).setTitle("Livros deste ciclo").setView(ScrollView(activity).apply {addView(body)})
                                .setNeutralButton(if(cycle.purchased.isEmpty())"Informar comprado" else "Editar comprado"){_,_->openEditCyclePurchasedDialog(entry,goal,cycle)}
                                .setNegativeButton("Fechar",null).create())
                        }.apply {background=null;setTextColor(ui.muted);gravity=Gravity.START;textSize=11f}
                    }
                }
            }
        }
    }
    private fun excludeFromPurchaseGoal(entry:ReadingGoalStore.Entry,goal:ReadingGoal,bookId:String){
        if(goal.metric!=GoalMetric.PURCHASE)return
        mutate {
            val updated=goal.copy(excluded=goal.excluded+bookId).validated()
            store.save(updated,entry.raw)
            dialogs.toList().forEach {it.dismiss()}
            dialogs.clear()
        }
    }

    /** Galeria centered editorial Purchase Cycle modal: cover-tinted top glow, stacked rewards, purchased book tracking, and cycle history. */
    private fun openPurchaseGalleryModal(goalId:String,initialCycleIndex:Int?=null){
        if(!valid())return
        val entry=store.entries().firstOrNull {it.id==goalId} ?: return
        val goal=entry.goal ?: return
        val books=repo.books(true)
        val sessions=repo.sessions()
        val now=System.currentTimeMillis()
        val progress=ReadingGoals.progress(goal,books,sessions,now)
        val unlockedCycles=ReadingGoals.unlockedCycles(goal,progress)
        val stackedRewards=ReadingGoals.stackedRewards(goal,progress)
        val currentSurplus=ReadingGoals.currentCycleProgress(goal,progress)
        val unlocked=unlockedCycles>0
        val hairline=ui.galleryHairline(105)
        val mintGreen=Color.rgb(126,224,164)
        var viewingIndex=(initialCycleIndex ?: goal.cycles.size).coerceIn(0,goal.cycles.size)

        showGalleryModal(
            heading=goal.name,
            trailingLabel="Editar",
            onTrailing={dlg->dlg.dismiss();edit(entry)},
        ){ body, dialog ->
            val cycleHost=ui.column()
            body.addView(cycleHost,LinearLayout.LayoutParams(-1,-2))

            fun renderCycle(){
                cycleHost.removeAllViews()
                val viewingPast=viewingIndex<goal.cycles.size
                val pastCycle=if(viewingPast) goal.cycles[viewingIndex] else null
                val cycleNumber=viewingIndex+1

                // 1) Cycle Navigator Ribbon (‹  CICLO N · 3:1  ›) + status counter
                val ribbon=ui.row().apply {gravity=Gravity.CENTER_VERTICAL}
                cycleHost.addView(ribbon,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(14)})

                val hasNav=goal.cycles.isNotEmpty()
                if(hasNav){
                    val canPrev=viewingIndex>0
                    val prevBtn=gText("‹",17f,if(canPrev)ui.text else ui.muted,medium=true).apply {
                        tag="goal-cycle-prev";gravity=Gravity.CENTER
                        isEnabled=canPrev;isFocusable=canPrev;alpha=if(canPrev) 1f else 0.30f
                        contentDescription="Ciclo anterior"
                        background=ui.pillShape(if(canPrev)ui.activeSurface else Color.TRANSPARENT,14,ui.galleryHairline(130))
                        setOnClickListener {if(viewingIndex>0){viewingIndex--;renderCycle()}}
                    }
                    ribbon.addView(prevBtn,LinearLayout.LayoutParams(ui.dp(28),ui.dp(28)).apply {marginEnd=ui.dp(8)})
                }

                val titleCol=ui.column()
                ribbon.addView(titleCol,LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=ui.dp(8)})
                titleCol.addView(
                    gText("CICLO $cycleNumber · ${goal.target}:${goal.reward}",10f,ui.text,medium=true).apply {
                        letterSpacing=0.09f;fontFeatureSettings="tnum";maxLines=1
                    },
                    LinearLayout.LayoutParams(-1,-2),
                )
                titleCol.addView(
                    gText(if(pastCycle!=null) ReadingDays.label(ReadingDays.at(pastCycle.at)) else "Ciclo atual",10f,ui.muted).apply {maxLines=1},
                    LinearLayout.LayoutParams(-1,-2),
                )

                if(hasNav){
                    val canNext=viewingIndex<goal.cycles.size
                    val nextBtn=gText("›",17f,if(canNext)ui.text else ui.muted,medium=true).apply {
                        tag="goal-cycle-next";gravity=Gravity.CENTER
                        isEnabled=canNext;isFocusable=canNext;alpha=if(canNext) 1f else 0.30f
                        contentDescription="Próximo ciclo"
                        background=ui.pillShape(if(canNext)ui.activeSurface else Color.TRANSPARENT,14,ui.galleryHairline(130))
                        setOnClickListener {if(viewingIndex<goal.cycles.size){viewingIndex++;renderCycle()}}
                    }
                    ribbon.addView(nextBtn,LinearLayout.LayoutParams(ui.dp(28),ui.dp(28)).apply {marginEnd=ui.dp(10)})
                }

                if(!viewingPast && unlockedCycles>1){
                    ribbon.addView(
                        gText("×$unlockedCycles",10.5f,mintGreen,medium=true).apply {
                            setPadding(ui.dp(7),ui.dp(3),ui.dp(7),ui.dp(3))
                            background=ui.pillShape(Color.argb(36,79,166,116),12,Color.argb(120,126,224,164))
                        },
                        LinearLayout.LayoutParams(-2,-2).apply {marginEnd=ui.dp(6)},
                    )
                }
                ribbon.addView(
                    gText(
                        if(viewingPast) "Resgatado ✓" else "${minOf(progress.value,goal.target.toLong())}/${goal.target} lidos",
                        11f,if(viewingPast) mintGreen else ui.accent,medium=true,
                    ).apply {fontFeatureSettings="tnum"},
                    LinearLayout.LayoutParams(-2,-2),
                )

                // 2) Hero Row: 3 Mini-cover slots (left) + Reward Ticket OR Purchased Book Cover (right)
                val heroRow=ui.row().apply {gravity=Gravity.CENTER_VERTICAL}
                cycleHost.addView(heroRow,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(14)})

                val slotsCol=ui.column()
                heroRow.addView(slotsCol,LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=ui.dp(12)})
                val coversRow=ui.row().apply {gravity=Gravity.TOP}
                slotsCol.addView(coversRow,LinearLayout.LayoutParams(-1,-2))
                val displayedCredits=pastCycle?.books ?: progress.credits
                val slotTarget=if(pastCycle!=null) maxOf(pastCycle.books.size,1) else goal.target
                val slots=minOf(slotTarget,3)
                repeat(slots){ index ->
                    val credit=displayedCredits.getOrNull(index)
                    val item=ui.column()
                    coversRow.addView(item,LinearLayout.LayoutParams(0,-2,1f).apply {if(index<slots-1) marginEnd=ui.dp(7)})
                    val frame=FrameLayout(activity).apply {
                        tag="goal-purchase-book:${goal.id}:$index"
                        contentDescription=credit?.let {"${it.title} · concluído"} ?: "Livro ${index+1} · a ler"
                        background=if(credit!=null) ui.pillShape(ui.activeSurface,6,ui.tint(ui.accent,165)) else GradientDrawable().apply {
                            setColor(Color.TRANSPARENT);cornerRadius=ui.dp(6).toFloat()
                            setStroke(ui.dp(1).coerceAtLeast(1),ui.galleryHairline(160),ui.dp(3).toFloat(),ui.dp(3).toFloat())
                        }
                        clipToOutline=true
                    }
                    item.addView(frame,LinearLayout.LayoutParams(-1,ui.dp(78)))
                    val bmp=credit?.let {images.thumbnail(it.cover)}
                    if(bmp!=null){
                        frame.addView(ImageView(activity).apply {scaleType=ImageView.ScaleType.CENTER_CROP;setImageBitmap(bmp)},FrameLayout.LayoutParams(-1,-1))
                    }else {
                        frame.addView(
                            gText(credit?.title?.take(1)?.uppercase() ?: "${index+1}",20f,if(credit!=null)ui.accent else ui.muted,serif=true).apply {gravity=Gravity.CENTER},
                            FrameLayout.LayoutParams(-1,-1),
                        )
                    }
                    if(credit!=null){
                        val checkBadge=ImageView(activity).apply {
                            background=GradientDrawable().apply {shape=GradientDrawable.OVAL;setColor(ui.accent)}
                            setImageDrawable(ui.symbol("check",ui.background,10))
                            setPadding(ui.dp(3),ui.dp(3),ui.dp(3),ui.dp(3))
                        }
                        frame.addView(checkBadge,FrameLayout.LayoutParams(ui.dp(16),ui.dp(16),Gravity.BOTTOM or Gravity.END).apply {setMargins(0,0,ui.dp(4),ui.dp(4))})
                        if(!viewingPast){
                            frame.isFocusable=true
                            frame.setOnClickListener {
                                tracked(AlertDialog.Builder(activity)
                                    .setTitle(credit.title)
                                    .setMessage(listOf(credit.author,"Concluído · ${ReadingDays.label(ReadingDays.at(credit.at))}").filter {it.isNotBlank()}.joinToString("\n"))
                                    .setNeutralButton("Retirar desta meta"){_,_->excludeFromPurchaseGoal(entry,goal,credit.bookId)}
                                    .setNegativeButton("Fechar",null).create())
                            }
                        }
                    }
                    item.addView(
                        gText(credit?.title ?: "A ler",9.5f,if(credit!=null)ui.text else ui.muted).apply {
                            maxLines=2;ellipsize=TextUtils.TruncateAt.END;gravity=Gravity.CENTER_HORIZONTAL
                        },
                        LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(5)},
                    )
                }
                if(slotTarget>slots){
                    slotsCol.addView(
                        gText("+ ${slotTarget-slots} no ciclo",10f,ui.muted),
                        LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(4)},
                    )
                }

                // Right Slot: Reward Ticket (current cycle) OR Purchased Book Cover (completed cycle)
                if(pastCycle!=null){
                    val resolvedPurchased=ReadingGoals.resolvePurchasedBooks(pastCycle,books)
                    val primaryPurchased=resolvedPurchased.firstOrNull()
                    val rightCol=ui.column().apply {
                        tag="goal-cycle-purchased:${pastCycle.id}"
                        gravity=Gravity.CENTER_HORIZONTAL;isFocusable=true
                        setOnClickListener {
                            dialog.dismiss()
                            openEditCyclePurchasedDialog(entry,goal,pastCycle,reopenGalleryCycle=cycleNumber)
                        }
                    }
                    heroRow.addView(rightCol,LinearLayout.LayoutParams(ui.dp(92),-2))
                    val pFrame=FrameLayout(activity).apply {
                        background=if(primaryPurchased!=null) ui.pillShape(ui.activeSurface,8,Color.argb(170,126,224,164))
                        else GradientDrawable().apply {
                            setColor(Color.TRANSPARENT);cornerRadius=ui.dp(8).toFloat()
                            setStroke(ui.dp(1).coerceAtLeast(1),ui.galleryHairline(165),ui.dp(3).toFloat(),ui.dp(3).toFloat())
                        }
                        clipToOutline=true
                    }
                    rightCol.addView(pFrame,LinearLayout.LayoutParams(ui.dp(74),ui.dp(100)))
                    if(primaryPurchased!=null){
                        val pBmp=primaryPurchased.cover.takeIf(String::isNotBlank)?.let(images::thumbnail)
                        if(pBmp!=null){
                            pFrame.addView(ImageView(activity).apply {scaleType=ImageView.ScaleType.CENTER_CROP;setImageBitmap(pBmp)},FrameLayout.LayoutParams(-1,-1))
                        }else {
                            pFrame.addView(
                                gText(primaryPurchased.title.take(1).uppercase(),24f,mintGreen,serif=true).apply {gravity=Gravity.CENTER},
                                FrameLayout.LayoutParams(-1,-1),
                            )
                        }
                        val badgeLabel=if(resolvedPurchased.size>1)"COMPRADOS (${resolvedPurchased.size})" else "COMPRADO"
                        val tagPill=gText(badgeLabel,7.5f,mintGreen,medium=true).apply {
                            gravity=Gravity.CENTER;letterSpacing=0.06f
                            setPadding(ui.dp(4),ui.dp(2),ui.dp(4),ui.dp(2))
                            background=ui.pillShape(Color.argb(215,12,16,20),4)
                        }
                        pFrame.addView(tagPill,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {topMargin=ui.dp(4)})
                    }else {
                        pFrame.addView(
                            gText("+ Escolher",10.5f,ui.accent,medium=true).apply {gravity=Gravity.CENTER},
                            FrameLayout.LayoutParams(-1,-1),
                        )
                    }
                    rightCol.addView(
                        gText(primaryPurchased?.title ?: "Informar livro",9.5f,if(primaryPurchased!=null)ui.text else ui.muted,medium=primaryPurchased!=null).apply {
                            maxLines=2;ellipsize=TextUtils.TruncateAt.END;gravity=Gravity.CENTER_HORIZONTAL
                        },
                        LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(5)},
                    )

                    // Status + quick edit line for past cycle
                    val boughtNames=resolvedPurchased.joinToString(", "){it.title}
                    val pStatusRow=ui.row().apply {gravity=Gravity.CENTER_VERTICAL}
                    cycleHost.addView(pStatusRow,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)})
                    pStatusRow.addView(
                        gText(if(boughtNames.isNotBlank()) "Comprado · $boughtNames" else "Livro comprado não informado",11.5f,if(boughtNames.isNotBlank()) mintGreen else ui.muted,medium=boughtNames.isNotBlank()).apply {
                            maxLines=1;ellipsize=TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=ui.dp(8)},
                    )
                    pStatusRow.addView(
                        gText(if(boughtNames.isNotBlank()) "Trocar" else "Escolher",11.5f,ui.accent,medium=true).apply {
                            isFocusable=true;setPadding(ui.dp(6),ui.dp(4),0,ui.dp(4))
                            setOnClickListener {
                                dialog.dismiss()
                                openEditCyclePurchasedDialog(entry,goal,pastCycle,reopenGalleryCycle=cycleNumber)
                            }
                        },
                        LinearLayout.LayoutParams(-2,-2),
                    )
                }else {
                    val displayCount=if(unlocked) stackedRewards else goal.reward
                    val ticketBg=if(unlocked) ui.pillShape(ui.activeSurface,16,ui.tint(ui.accent,180)) else ui.pillShape(ui.background,16,ui.galleryHairline(125))
                    val ticket=ui.column().apply {
                        tag="goal-purchase-reward:${goal.id}"
                        gravity=Gravity.CENTER
                        background=ticketBg
                        setPadding(ui.dp(8),ui.dp(10),ui.dp(8),ui.dp(10))
                        contentDescription="$displayCount ${if(displayCount==1)"livro" else "livros"} · ${if(unlocked)"compra liberada" else "compra bloqueada"}"
                    }
                    heroRow.addView(ticket,LinearLayout.LayoutParams(ui.dp(94),ui.dp(118)))
                    ticket.addView(
                        gText(if(unlockedCycles>1)"STACK" else "RECOMPENSA",8.5f,if(unlocked)ui.accent else ui.muted,medium=true).apply {
                            letterSpacing=0.10f;gravity=Gravity.CENTER
                        },
                        LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(2)},
                    )
                    ticket.addView(
                        gText(displayCount.toString(),38f,if(unlocked)ui.accent else ui.muted,serif=true).apply {
                            gravity=Gravity.CENTER;fontFeatureSettings="tnum"
                        },
                        LinearLayout.LayoutParams(-1,-2),
                    )
                    ticket.addView(
                        gText(if(displayCount==1)"livro" else "livros",10.5f,if(unlocked)ui.text else ui.muted).apply {gravity=Gravity.CENTER},
                        LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(6)},
                    )
                    val seal=ui.row().apply {gravity=Gravity.CENTER}
                    ticket.addView(seal,LinearLayout.LayoutParams(-2,-2))
                    seal.addView(ImageView(activity).apply {setImageDrawable(ui.symbol(if(unlocked)"check" else "lock",if(unlocked)mintGreen else ui.muted,11))},LinearLayout.LayoutParams(ui.dp(11),ui.dp(11)).apply {marginEnd=ui.dp(3)})
                    seal.addView(gText(if(unlocked && unlockedCycles>1)"×$unlockedCycles LIVRES" else if(unlocked)"LIBERADA" else "BLOQUEADA",8.5f,if(unlocked)mintGreen else ui.muted,medium=true),LinearLayout.LayoutParams(-2,-2))

                    // 3) Status + surplus progress toward next stack
                    val statusStr=when {
                        unlocked && unlockedCycles>1 -> "$unlockedCycles ciclos acumulados ($stackedRewards ${if(stackedRewards==1)"livro" else "livros"} para comprar)"
                        unlocked -> "Compra liberada para ${if(goal.reward==1)"1 livro" else "${goal.reward} livros"}"
                        progress.remaining(goal)==1L -> "Falta 1 leitura para liberar"
                        else -> "Faltam ${progress.remaining(goal)} leituras para liberar"
                    }
                    cycleHost.addView(
                        gText(statusStr,12f,if(unlocked)mintGreen else ui.accent,medium=true).apply {tag="goal-purchase-status:${goal.id}"},
                        LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(if(unlocked && currentSurplus>0) 3 else 12)},
                    )
                    if(unlocked && currentSurplus>0){
                        cycleHost.addView(
                            gText("+$currentSurplus/${goal.target} lidos para o próximo stack",11f,ui.muted).apply {fontFeatureSettings="tnum"},
                            LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(12)},
                        )
                    }

                    // 4) Primary action when unlocked
                    if(unlocked){
                        val btn=gText("Registrar compra",13f,ui.background,medium=true).apply {
                            tag="goal-purchase:${goal.id}"
                            gravity=Gravity.CENTER;minHeight=ui.dp(44);isFocusable=true
                            setPadding(ui.dp(16),ui.dp(11),ui.dp(16),ui.dp(11))
                            background=ui.pillRipple(ui.accent,22,darkRipple=true)
                            setOnClickListener {
                                dialog.dismiss()
                                openRedeemPurchaseGalleryModal(entry,goal)
                            }
                        }
                        cycleHost.addView(btn,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(16)})
                    }
                }

                // 5) Credits list for the currently viewed cycle
                cycleHost.addView(View(activity).apply {setBackgroundColor(hairline)},LinearLayout.LayoutParams(-1,1).apply {bottomMargin=ui.dp(12)})
                val cycleBooks=pastCycle?.books ?: progress.credits.take(goal.target)
                cycleHost.addView(
                    gText(if(pastCycle!=null) "LIDOS NESTE CICLO" else "LEITURAS DO CICLO ATUAL",10f,ui.muted,medium=true).apply {letterSpacing=0.08f},
                    LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(8)},
                )
                if(cycleBooks.isEmpty()){
                    cycleHost.addView(gText("Nenhuma leitura contabilizada ainda",12f,ui.muted),LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(14)})
                }else {
                    cycleBooks.forEach { credit ->
                        val row=ui.row().apply {
                            tag="goal-credit:${credit.bookId}";gravity=Gravity.CENTER_VERTICAL
                            setPadding(0,ui.dp(6),0,ui.dp(6))
                            if(!viewingPast){
                                isFocusable=true
                                setOnClickListener {
                                    tracked(AlertDialog.Builder(activity)
                                        .setTitle(credit.title)
                                        .setMessage(listOf(credit.author,"Concluído · ${ReadingDays.label(ReadingDays.at(credit.at))}").filter {it.isNotBlank()}.joinToString("\n"))
                                        .setNeutralButton("Retirar desta meta"){_,_->excludeFromPurchaseGoal(entry,goal,credit.bookId)}
                                        .setNegativeButton("Fechar",null).create())
                                }
                            }
                        }
                        cycleHost.addView(row,LinearLayout.LayoutParams(-1,-2))
                        val img=ImageView(activity).apply {
                            scaleType=ImageView.ScaleType.CENTER_CROP
                            background=ui.pillShape(ui.activeSurface,4);clipToOutline=true
                            setImageDrawable(br.com.viblio.ui.ViblioBookMarkDrawable(ui.accent,Color.WHITE,scale=0.52f,backgroundColor=ui.activeSurface))
                            images.thumbnail(credit.cover)?.let(::setImageBitmap)
                        }
                        row.addView(img,LinearLayout.LayoutParams(ui.dp(30),ui.dp(44)).apply {marginEnd=ui.dp(10)})
                        val col=ui.column();row.addView(col,LinearLayout.LayoutParams(0,-2,1f))
                        col.addView(gText(credit.title,13f,ui.text,medium=true).apply {maxLines=1;ellipsize=TextUtils.TruncateAt.END},LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(2)})
                        col.addView(gText("Concluído · ${ReadingDays.label(ReadingDays.at(credit.at))}",10.5f,ui.muted),LinearLayout.LayoutParams(-1,-2))
                    }
                    cycleHost.addView(View(activity),LinearLayout.LayoutParams(1,ui.dp(10)))
                }

                // 6) History of redeemed cycles (with mini-cover of the purchased book; tapping jumps straight to that cycle)
                cycleHost.addView(View(activity).apply {setBackgroundColor(hairline)},LinearLayout.LayoutParams(-1,1).apply {bottomMargin=ui.dp(12)})
                cycleHost.addView(
                    gText("HISTÓRICO DE CICLOS",10f,ui.muted,medium=true).apply {letterSpacing=0.08f},
                    LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(8)},
                )
                if(goal.cycles.isEmpty()){
                    cycleHost.addView(gText("Nenhuma compra registrada ainda",12f,ui.muted),LinearLayout.LayoutParams(-1,-2))
                }else {
                    goal.cycles.asReversed().forEachIndexed { idx, cycle ->
                        val cIdx=goal.cycles.lastIndex-idx
                        val cNum=cIdx+1
                        val isSelected=viewingIndex==cIdx
                        val resolved=ReadingGoals.resolvePurchasedBooks(cycle,books)
                        val primary=resolved.firstOrNull()
                        val boughtTitle=resolved.joinToString(", "){it.title}
                        val row=ui.row().apply {
                            gravity=Gravity.CENTER_VERTICAL
                            setPadding(ui.dp(6),ui.dp(8),ui.dp(6),ui.dp(8));isFocusable=true
                            if(isSelected) background=ui.pillShape(ui.tint(ui.accent,28),10)
                            setOnClickListener {
                                viewingIndex=cIdx
                                renderCycle()
                            }
                        }
                        cycleHost.addView(row,LinearLayout.LayoutParams(-1,-2))
                        val miniCov=FrameLayout(activity).apply {
                            background=ui.pillShape(ui.activeSurface,4,ui.galleryHairline(130))
                            clipToOutline=true
                        }
                        row.addView(miniCov,LinearLayout.LayoutParams(ui.dp(24),ui.dp(36)).apply {marginEnd=ui.dp(10)})
                        val miniBmp=primary?.cover?.takeIf(String::isNotBlank)?.let(images::thumbnail)
                        if(miniBmp!=null){
                            miniCov.addView(ImageView(activity).apply {scaleType=ImageView.ScaleType.CENTER_CROP;setImageBitmap(miniBmp)},FrameLayout.LayoutParams(-1,-1))
                        }else {
                            miniCov.addView(
                                gText(primary?.title?.take(1)?.uppercase() ?: "★",11f,if(primary!=null) mintGreen else ui.muted,serif=true).apply {gravity=Gravity.CENTER},
                                FrameLayout.LayoutParams(-1,-1),
                            )
                        }
                        val col=ui.column();row.addView(col,LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=ui.dp(8)})
                        val primaryText=if(boughtTitle.isNotBlank()) boughtTitle else if(cycle.reward==1)"1 livro comprado" else "${cycle.reward} livros comprados"
                        col.addView(
                            gText(primaryText,13.5f,if(boughtTitle.isNotBlank()) ui.text else ui.muted,serif=boughtTitle.isNotBlank()).apply {
                                maxLines=1;ellipsize=TextUtils.TruncateAt.END
                            },
                            LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(2)},
                        )
                        col.addView(
                            gText("Ciclo $cNum · ${ReadingDays.label(ReadingDays.at(cycle.at))}",10.5f,ui.muted),
                            LinearLayout.LayoutParams(-1,-2),
                        )
                        row.addView(gText(if(isSelected)"●" else "›",if(isSelected)11f else 17f,if(isSelected) mintGreen else ui.accent),LinearLayout.LayoutParams(-2,-2))
                        if(idx<goal.cycles.lastIndex){
                            cycleHost.addView(View(activity).apply {setBackgroundColor(hairline)},LinearLayout.LayoutParams(-1,1))
                        }
                    }
                }
            }

            renderCycle()
        }
    }

    /** Clean flat matte bottom sheet (zero radial glow, underlined fields, grounded buttons). */
    private fun showCleanBottomSheet(
        heading:String,
        meta:String?=null,
        build:(LinearLayout,Dialog)->Unit,
    ):Dialog {
        val gallery=isGalleryMode()
        val dialog=Dialog(activity)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val sheetBg=GradientDrawable().apply {
            setColor(ui.surface)
            val r=if(gallery) ui.dp(20).toFloat() else 0f
            cornerRadii=floatArrayOf(r,r,r,r,0f,0f,0f,0f)
        }
        val card=ui.column().apply {
            background=sheetBg
            setPadding(ui.dp(20),ui.dp(10),ui.dp(20),ui.dp(20))
        }
        if(gallery){
            val handle=View(activity).apply {
                background=ui.pillShape(ui.galleryHairline(150),4)
            }
            card.addView(handle,LinearLayout.LayoutParams(ui.dp(36),ui.dp(4)).apply {
                gravity=Gravity.CENTER_HORIZONTAL;bottomMargin=ui.dp(14)
            })
        }
        val headRow=ui.row().apply {gravity=Gravity.CENTER_VERTICAL}
        card.addView(headRow,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(16)})
        headRow.addView(
            gText(heading,16.5f,ui.text,medium=true).apply {maxLines=1;ellipsize=TextUtils.TruncateAt.END},
            LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=ui.dp(8)},
        )
        if(!meta.isNullOrBlank()){
            headRow.addView(
                gText(meta,11.5f,ui.muted).apply {maxLines=1;fontFeatureSettings="tnum"},
                LinearLayout.LayoutParams(-2,-2),
            )
        }
        val body=ui.column()
        card.addView(body,LinearLayout.LayoutParams(-1,-2))
        build(body,dialog)
        val scroll=ScrollView(activity).apply {isVerticalScrollBarEnabled=false;addView(card,FrameLayout.LayoutParams(-1,-2))}
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.55f)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialogs.add(dialog)
        dialog.setOnDismissListener {dialogs.remove(dialog)}
        dialog.show()
        return dialog
    }

    private fun underlineDrawable(focused:Boolean):Drawable = object:Drawable() {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color=if(focused) ui.accent else ui.galleryHairline(165)
        }
        override fun draw(canvas:Canvas){
            val h=ui.dp(if(focused) 2 else 1).coerceAtLeast(1).toFloat()
            canvas.drawRect(bounds.left.toFloat(),bounds.bottom-h,bounds.right.toFloat(),bounds.bottom.toFloat(),paint)
        }
        override fun setAlpha(alpha:Int){paint.alpha=alpha}
        override fun setColorFilter(colorFilter:ColorFilter?){paint.colorFilter=colorFilter}
        @Deprecated("Deprecated in Java")
        override fun getOpacity()=PixelFormat.TRANSLUCENT
    }

    private fun buildUnderlinedInput(hintText:String,initialText:String):EditText = EditText(activity).apply {
        hint=hintText
        if(initialText.isNotBlank()){setText(initialText);setSelection(initialText.length)}
        setTextColor(ui.text);setHintTextColor(ui.tint(ui.muted,150))
        textSize=15.5f;isSingleLine=true
        filters=arrayOf(InputFilter.LengthFilter(200))
        background=underlineDrawable(false)
        setPadding(0,ui.dp(4),0,ui.dp(8))
        setOnFocusChangeListener {_,hasFocus->background=underlineDrawable(hasFocus)}
    }

    private fun addFlatPickerRow(parent:LinearLayout,label:String,accentText:Boolean=false,bottomMarginDp:Int=12,onClick:()->Unit){
        val gallery=isGalleryMode()
        val row=ui.row().apply {
            gravity=Gravity.CENTER_VERTICAL
            isFocusable=true
            setPadding(ui.dp(12),ui.dp(11),ui.dp(12),ui.dp(11))
            background=if(gallery) ui.pillRipple(ui.activeSurface,10) else ui.outlined(ui.activeSurface,ui.lineColor,0)
            setOnClickListener {onClick()}
        }
        row.addView(
            gText(label,13f,if(accentText) ui.accent else ui.text,medium=true),
            LinearLayout.LayoutParams(0,-2,1f),
        )
        row.addView(gText("›",16f,ui.muted),LinearLayout.LayoutParams(-2,-2))
        parent.addView(row,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(bottomMarginDp)})
    }

    fun openPurchaseRedeem(entryId:String){
        if(!valid())return
        val entry=store.entries().firstOrNull {it.id==entryId && it.goal?.metric==GoalMetric.PURCHASE} ?: return
        val goal=entry.goal ?: return
        openRedeemPurchaseGalleryModal(entry,goal,null)
    }

    /** Re-opens the purchase redeem or cycle-edit sheet with a book picked from the real visual Shelf. */
    fun openPurchaseRedeemWithBook(entryId:String,pickedBook:LibraryBook?=null,cycleId:String?=null){
        if(!valid())return
        val entry=store.entries().firstOrNull {it.id==entryId && it.goal?.metric==GoalMetric.PURCHASE} ?: return
        val goal=entry.goal ?: return
        if(cycleId!=null){
            val cycleIdx=goal.cycles.indexOfFirst {it.id==cycleId}
            val cycle=goal.cycles.getOrNull(cycleIdx) ?: return
            openEditCyclePurchasedDialog(
                entry=entry,
                goal=goal,
                cycle=cycle,
                reopenGalleryCycle=if(isGalleryMode()) cycleIdx+1 else null,
                pickedBook=pickedBook,
            )
            return
        }
        openRedeemPurchaseGalleryModal(entry,goal,pickedBook)
    }

    private fun resolvePurchasedForSave(typed:String,pickedBook:LibraryBook?):Pair<List<String>,List<GoalPurchasedBook>> {
        if(typed.isEmpty()) return emptyList<String>() to emptyList()
        val typedKey=ShelfFilters.key(typed)
        val matched=if(pickedBook!=null && ShelfFilters.key(pickedBook.title)==typedKey) {
            pickedBook
        } else if(typedKey.isNotBlank()) {
            repo.books(true)
                .filter {ShelfFilters.key(it.title)==typedKey}
                .sortedWith(compareBy<LibraryBook> {if(it.archived) 1 else 0}.thenBy {if(it.cover.isBlank()) 1 else 0})
                .firstOrNull()
        } else null
        val pb=if(matched!=null) GoalPurchasedBook(matched.id,typed,matched.cover) else GoalPurchasedBook(title=typed)
        return listOf(typed) to listOf(pb)
    }

    /** Clean bottom sheet to record which book was bought with the unlocked purchase reward. */
    private fun openRedeemPurchaseGalleryModal(entry:ReadingGoalStore.Entry,goal:ReadingGoal,pickedBook:LibraryBook?=null){
        if(!valid())return
        val gallery=isGalleryMode()
        val wishlistHandler=onRedeemPurchaseWithWishlist
        val shelfPicker=onPickBookFromShelfForPurchase
        val metaLabel=if(goal.reward==1)"1 livro liberado" else "${goal.reward} livros liberados"
        showCleanBottomSheet(heading="Registrar compra",meta=metaLabel){ body, dialog ->
            body.addView(gText("Título",11f,ui.muted),LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(4)})
            val titleInput=buildUnderlinedInput("Ex.: Duna",pickedBook?.title.orEmpty())
            body.addView(titleInput,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(14)})

            addFlatPickerRow(body,"Escolher da Estante",bottomMarginDp=if(wishlistHandler!=null) 8 else 16){
                if(shelfPicker!=null){
                    dialog.dismiss()
                    shelfPicker(entry.id,goal.name,null)
                }else {
                    Toast.makeText(activity,"Abra a Estante para escolher um livro.",Toast.LENGTH_SHORT).show()
                }
            }
            if(wishlistHandler!=null){
                addFlatPickerRow(body,"Escolher da Wishlist",accentText=true,bottomMarginDp=16){
                    val fresh=ReadingGoals.progress(goal,repo.books(true),repo.sessions(),System.currentTimeMillis())
                    if(fresh.value>=goal.target){
                        dialog.dismiss()
                        wishlistHandler(entry,goal,fresh)
                    }else {
                        Toast.makeText(activity,"A compra ainda não foi liberada.",Toast.LENGTH_LONG).show()
                    }
                }
            }

            val actions=ui.row().apply {gravity=Gravity.CENTER_VERTICAL or Gravity.END}
            body.addView(actions,LinearLayout.LayoutParams(-1,-2))
            actions.addView(
                Button(activity).apply {
                    id=android.R.id.button2;text="Cancelar";isAllCaps=false;textSize=13f
                    setTextColor(ui.muted);gravity=Gravity.CENTER;minWidth=0;minHeight=ui.dp(40)
                    stateListAnimator=null;background=null;includeFontPadding=false
                    typeface=Typeface.create("sans-serif",Typeface.NORMAL)
                    setPadding(ui.dp(14),ui.dp(8),ui.dp(14),ui.dp(8))
                    setOnClickListener {
                        dialog.dismiss()
                        if(gallery) openPurchaseGalleryModal(entry.id)
                    }
                },
                LinearLayout.LayoutParams(-2,-2).apply {marginEnd=ui.dp(8)},
            )
            actions.addView(
                Button(activity).apply {
                    id=android.R.id.button1;text="Salvar";isAllCaps=false;textSize=13f
                    setTextColor(ui.background);gravity=Gravity.CENTER;minWidth=0;minHeight=ui.dp(40)
                    stateListAnimator=null;includeFontPadding=false
                    typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
                    setPadding(ui.dp(20),ui.dp(9),ui.dp(20),ui.dp(9))
                    background=if(gallery) ui.pillRipple(ui.accent,10,darkRipple=true) else ui.outlined(ui.accent,ui.accent,0)
                    setOnClickListener {
                        val typed=titleInput.text.toString().trim()
                        val (bought,boughtBooks)=resolvePurchasedForSave(typed,pickedBook)
                        val redeemedIndex=goal.cycles.size
                        mutate {
                            val fresh=ReadingGoals.progress(goal,repo.books(true),repo.sessions(),System.currentTimeMillis())
                            store.save(ReadingGoals.purchase(goal,fresh,System.currentTimeMillis(),bought,boughtBooks),entry.raw)
                        }
                        dialog.dismiss()
                        if(gallery) openPurchaseGalleryModal(entry.id,initialCycleIndex=redeemedIndex)
                    }
                },
                LinearLayout.LayoutParams(-2,-2),
            )
        }
    }

    private fun openEditCyclePurchasedDialog(
        entry:ReadingGoalStore.Entry,
        goal:ReadingGoal,
        cycle:GoalCycle,
        reopenGalleryCycle:Int?=null,
        pickedBook:LibraryBook?=null,
    ){
        if(!valid())return
        val gallery=isGalleryMode()
        val shelfPicker=onPickBookFromShelfForPurchase
        val cycleNumber=reopenGalleryCycle ?: (goal.cycles.indexOfFirst {it.id==cycle.id}+1).coerceAtLeast(1)
        val initialText=pickedBook?.title ?: cycle.purchased.joinToString(", ")
        showCleanBottomSheet(heading="Livro comprado",meta="Ciclo $cycleNumber"){ body, dialog ->
            body.addView(gText("Título",11f,ui.muted),LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(4)})
            val input=buildUnderlinedInput("Título do livro comprado",initialText)
            body.addView(input,LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=ui.dp(14)})

            addFlatPickerRow(body,"Escolher da Estante",bottomMarginDp=16){
                if(shelfPicker!=null){
                    dialog.dismiss()
                    shelfPicker(entry.id,goal.name,cycle.id)
                }else {
                    Toast.makeText(activity,"Abra a Estante para escolher um livro.",Toast.LENGTH_SHORT).show()
                }
            }

            val actions=ui.row().apply {gravity=Gravity.CENTER_VERTICAL or Gravity.END}
            body.addView(actions,LinearLayout.LayoutParams(-1,-2))
            actions.addView(
                Button(activity).apply {
                    id=android.R.id.button2;text="Cancelar";isAllCaps=false;textSize=13f
                    setTextColor(ui.muted);gravity=Gravity.CENTER;minWidth=0;minHeight=ui.dp(40)
                    stateListAnimator=null;background=null;includeFontPadding=false
                    typeface=Typeface.create("sans-serif",Typeface.NORMAL)
                    setPadding(ui.dp(14),ui.dp(8),ui.dp(14),ui.dp(8))
                    setOnClickListener {
                        dialog.dismiss()
                        if(reopenGalleryCycle!=null) openPurchaseGalleryModal(entry.id,initialCycleIndex=reopenGalleryCycle-1)
                    }
                },
                LinearLayout.LayoutParams(-2,-2).apply {marginEnd=ui.dp(8)},
            )
            actions.addView(
                Button(activity).apply {
                    id=android.R.id.button1;text="Salvar";isAllCaps=false;textSize=13f
                    setTextColor(ui.background);gravity=Gravity.CENTER;minWidth=0;minHeight=ui.dp(40)
                    stateListAnimator=null;includeFontPadding=false
                    typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
                    setPadding(ui.dp(20),ui.dp(9),ui.dp(20),ui.dp(9))
                    background=if(gallery) ui.pillRipple(ui.accent,10,darkRipple=true) else ui.outlined(ui.accent,ui.accent,0)
                    setOnClickListener {
                        val raw=input.text.toString().trim()
                        val (list,booksList)=resolvePurchasedForSave(raw,pickedBook)
                        mutate {store.save(ReadingGoals.updateCyclePurchased(goal,cycle.id,list,booksList),entry.raw)}
                        dialog.dismiss()
                        if(reopenGalleryCycle!=null) openPurchaseGalleryModal(entry.id,initialCycleIndex=reopenGalleryCycle-1)
                    }
                },
                LinearLayout.LayoutParams(-2,-2),
            )
        }
    }

    private fun purchase(parent:LinearLayout,entry:ReadingGoalStore.Entry,goal:ReadingGoal,progress:GoalProgress):LinearLayout {
        val unlockedCycles=ReadingGoals.unlockedCycles(goal,progress)
        val stackedRewards=ReadingGoals.stackedRewards(goal,progress)
        val unlocked=unlockedCycles>0
        val ribbon=ui.row();parent.addView(ribbon)
        ui.label(ribbon,if(unlockedCycles>1)"CICLO ${goal.cycles.size+1} · ×$unlockedCycles STACK" else "CICLO ${goal.cycles.size+1}",9,ui.muted).apply {letterSpacing=.12f;layoutParams=LinearLayout.LayoutParams(0,-2,1f)}
        ui.label(ribbon,"${minOf(progress.value,goal.target.toLong())} / ${goal.target} lidos",11,ui.accent).layoutParams=LinearLayout.LayoutParams(-2,-2)
        val body=ui.row();parent.addView(body,LinearLayout.LayoutParams(-1,-2).apply {topMargin=ui.dp(8);bottomMargin=ui.dp(8)})
        val earned=ui.column();body.addView(earned,LinearLayout.LayoutParams(0,-2,1f))
        val covers=ui.row().apply {gravity=Gravity.TOP};earned.addView(covers)
        val slots=minOf(goal.target,3)
        repeat(slots){index->
            val credit=progress.credits.getOrNull(index)
            val item=ui.column();covers.addView(item,LinearLayout.LayoutParams(ui.dp(46),-2).apply {marginEnd=ui.dp(7)})
            val cover=FrameLayout(activity).apply {background=ui.outlined(ui.surface,if(credit==null)ui.lineColor else ui.accent,0);contentDescription=credit?.let {"${it.title} · concluído"} ?: "Livro ${index+1} · a ler";tag="goal-purchase-book:${goal.id}:$index"}
            item.addView(cover,LinearLayout.LayoutParams(-1,ui.dp(68)))
            val photo=credit?.let {images.thumbnail(it.cover)}
            if(photo!=null)cover.addView(ImageView(activity).apply {scaleType=ImageView.ScaleType.FIT_CENTER;setImageBitmap(photo)},FrameLayout.LayoutParams(-1,-1).apply {setMargins(ui.dp(1),ui.dp(1),ui.dp(1),ui.dp(1))})
            else cover.addView(TextView(activity).apply {text=credit?.title?.take(1)?.uppercase() ?: "${index+1}";setTextColor(if(credit!=null)ui.accent else ui.muted);typeface=Typeface.create("serif",Typeface.NORMAL);textSize=24f;gravity=Gravity.CENTER},FrameLayout.LayoutParams(-1,-1))
            if(credit!=null){
                cover.addView(ImageView(activity).apply {background=ui.shape(ui.accent,0);setImageDrawable(ui.symbol("check",ui.background,12));setPadding(ui.dp(2),ui.dp(2),ui.dp(2),ui.dp(2))},FrameLayout.LayoutParams(ui.dp(16),ui.dp(16),Gravity.BOTTOM or Gravity.END))
                cover.setOnClickListener {
                    tracked(AlertDialog.Builder(activity)
                        .setTitle(credit.title)
                        .setMessage(listOf(credit.author,"Concluído · ${ReadingDays.label(ReadingDays.at(credit.at))}").filter {it.isNotBlank()}.joinToString("\n"))
                        .setNeutralButton("Retirar desta meta"){_,_->excludeFromPurchaseGoal(entry,goal,credit.bookId)}
                        .setNegativeButton("Fechar",null).create())
                }
            }
            ui.label(item,credit?.title ?: "A ler",9,if(credit!=null)ui.text else ui.muted).apply {maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;(layoutParams as LinearLayout.LayoutParams).topMargin=ui.dp(4)}
        }
        if(goal.target>slots)ui.label(earned,"+ ${goal.target-slots} no ciclo",10,ui.muted)
        val displayReward=if(unlocked) stackedRewards else goal.reward
        val ticket=ui.column().apply {gravity=Gravity.CENTER;background=ui.outlined(if(unlocked)ui.activeSurface else ui.surface,if(unlocked)ui.accent else ui.lineColor,0);setPadding(ui.dp(5),ui.dp(6),ui.dp(5),ui.dp(6));tag="goal-purchase-reward:${goal.id}";contentDescription="$displayReward ${if(displayReward==1)"livro" else "livros"} · ${if(unlocked)"compra liberada" else "compra bloqueada"}"}
        body.addView(ticket,LinearLayout.LayoutParams(ui.dp(88),ui.dp(112)).apply {marginStart=ui.dp(12)})
        ui.label(ticket,if(unlockedCycles>1)"STACK" else "RECOMPENSA",8,ui.muted).apply {gravity=Gravity.CENTER;letterSpacing=.08f}
        title(ticket,displayReward.toString(),42,ui.accent).apply {gravity=Gravity.CENTER;(layoutParams as LinearLayout.LayoutParams).bottomMargin=0}
        ui.label(ticket,if(displayReward==1)"livro" else "livros",10,ui.text).gravity=Gravity.CENTER
        val seal=ui.row().apply {gravity=Gravity.CENTER};ticket.addView(seal)
        seal.addView(ImageView(activity).apply {setImageDrawable(ui.symbol(if(unlocked)"check" else "lock",if(unlocked)ui.accent else ui.muted,12))},LinearLayout.LayoutParams(ui.dp(12),ui.dp(12)).apply {marginEnd=ui.dp(3)})
        ui.label(seal,if(unlocked)"LIBERADA" else "BLOQUEADA",8,if(unlocked)ui.accent else ui.muted).layoutParams=LinearLayout.LayoutParams(-2,-2)
        ui.label(parent,if(unlockedCycles>1)"$unlockedCycles compras acumuladas ($stackedRewards livros)" else if(unlocked)"Compra liberada" else if(progress.remaining(goal)==1L)"Falta 1 leitura" else "Faltam ${progress.remaining(goal)} leituras",11,ui.accent).tag="goal-purchase-status:${goal.id}"
        if(progress.value>goal.target)ui.label(parent,"+ ${numbers.format(progress.value-goal.target)} para o próximo ciclo",10,ui.muted)
        val actions=ui.row();parent.addView(actions)
        val details=ui.column();actions.addView(details,LinearLayout.LayoutParams(0,-2,1f))
        if(unlocked)ui.action(actions,"Registrar compra",primary=true){confirmPurchase(entry)}.apply {tag="goal-purchase:${goal.id}";minHeight=ui.dp(36);textSize=11f;layoutParams=LinearLayout.LayoutParams(-2,ui.dp(36))}
        return details
    }
    private fun creditRow(parent:LinearLayout,credit:GoalCredit,pages:Boolean,sessions:List<ReadingSession>,goal:ReadingGoal?=null,entry:ReadingGoalStore.Entry?=null){
        val row=ui.row().apply {tag="goal-credit:${credit.bookId}";setPadding(0,ui.dp(6),0,ui.dp(6));isFocusable=true};parent.addView(row)
        val image=ImageView(activity).apply {scaleType=ImageView.ScaleType.FIT_CENTER;setImageDrawable(if(ui.rectilinear) br.com.viblio.ui.ViblioBookMarkDrawable(ui.accent,android.graphics.Color.WHITE,scale=0.52f,backgroundColor=ui.activeSurface) else ui.symbol("books",ui.muted,32));images.thumbnail(credit.cover)?.let(::setImageBitmap)}
        row.addView(image,LinearLayout.LayoutParams(ui.dp(34),ui.dp(50)).apply {marginEnd=ui.dp(10)})
        val labels=ui.column();row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        ui.label(labels,credit.title,13).apply {maxLines=2}
        ui.label(labels,if(pages)if(credit.pages==1L)"1 página" else "${numbers.format(credit.pages)} páginas" else "Concluído · ${ReadingDays.label(ReadingDays.at(credit.at))}",10,ui.muted)
        row.setOnClickListener {
            val records=sessions.filter {it.id in credit.sessionIds}
            val message=if(records.isEmpty())credit.author else records.sortedBy {it.finishedAt}.joinToString("\n\n"){"${ReadingDays.label(it.readingDay ?: ReadingDays.at(it.startedAt))}\nPáginas ${if(pages && goal!=null && it.startedAt<goal.fromAt)maxOf(it.startPage,goal.baseline[it.bookId] ?: 0)else it.startPage} → ${it.endPage} · ${readingTime(it.durationMs)}"}
            val builder=AlertDialog.Builder(activity).setTitle(credit.title).setMessage(message).setNegativeButton("Fechar",null)
            if(goal!=null && entry!=null && goal.metric==GoalMetric.PURCHASE){
                builder.setNeutralButton("Retirar desta meta"){_,_->excludeFromPurchaseGoal(entry,goal,credit.bookId)}
            }
            tracked(builder.create())
        }
    }
    private fun confirmPurchase(entry:ReadingGoalStore.Entry,pickedBook:LibraryBook?=null){
        val goal=entry.goal ?: return
        openRedeemPurchaseGalleryModal(entry,goal,pickedBook)
    }
    private fun remove(entry:ReadingGoalStore.Entry){tracked(AlertDialog.Builder(activity).setTitle("Remover meta?").setPositiveButton("Remover"){_,_->mutate {store.remove(entry)}}.setNegativeButton("Cancelar",null).create())}
    private fun edit(entry:ReadingGoalStore.Entry?,defaultMetric:GoalMetric?=null){
        if(!valid())return
        val old=entry?.goal
        val body=ui.column().apply {setPadding(ui.dp(20),ui.dp(8),ui.dp(20),ui.dp(8))}
        fun text(value:String)=ui.label(body,value,12,ui.muted)
        fun input(hint:String,limit:Int,numeric:Boolean=false)=EditText(activity).apply {this.hint=hint;isSingleLine=true;filters=arrayOf(android.text.InputFilter.LengthFilter(limit));inputType=if(numeric)android.text.InputType.TYPE_CLASS_NUMBER else android.text.InputType.TYPE_CLASS_TEXT;setTextColor(ui.text);setHintTextColor(ui.muted);body.addView(this,LinearLayout.LayoutParams(-1,ui.dp(48)))}
        text("Nome da meta");val name=input("Nome",80).apply {tag="goal-name";setText(old?.name.orEmpty())}
        fun spinner(label:String,options:List<String>,position:Int)=Spinner(activity).apply {text(label);adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,options);setSelection(position);body.addView(this,LinearLayout.LayoutParams(-1,ui.dp(44)));contentDescription=label}
        val metric=spinner("Tipo",GoalMetric.entries.map {it.label},old?.metric?.ordinal ?: defaultMetric?.ordinal ?: 0).apply {isEnabled=old==null;tag="goal-metric"}
        val targetLabel=text("Quantidade")
        val target=input("Quantidade",8,true).apply {tag="goal-target";setText((old?.target ?: 12).toString())}
        val rewardLabel=text("Livros para comprar");val reward=input("Quantidade",3,true).apply {tag="goal-reward";setText((old?.reward ?: 1).toString())}
        val period=spinner("Período",GoalPeriod.entries.map {it.label},old?.period?.ordinal ?: GoalPeriod.YEAR.ordinal).apply {tag="goal-period"}
        val kinds=listOf("book","manga","comic","all")
        val kind=spinner("Leituras",kinds.map(::kindName),kinds.indexOf(old?.kind ?: "book")).apply {tag="goal-kind"}
        val include=CheckBox(activity).apply {text="Incluir leituras deste período";setTextColor(ui.text);isChecked=old!=null && old.fromAt<old.createdAt;isEnabled=old==null;tag="goal-include-period"};body.addView(include)
        metric.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:View?,position:Int,id:Long){
                val selected=GoalMetric.entries[position];val purchase=selected==GoalMetric.PURCHASE
                reward.visibility=if(purchase)View.VISIBLE else View.GONE;rewardLabel.visibility=reward.visibility;include.visibility=if(purchase)View.GONE else View.VISIBLE
                targetLabel.text=if(selected==GoalMetric.PAGES)"Páginas para ler" else "Livros para ler"
                if(old==null){target.setText(when(selected){GoalMetric.PAGES->"500";GoalMetric.BOOKS->"12";else->"3"});period.setSelection(when(selected){GoalMetric.PAGES->GoalPeriod.MONTH.ordinal;GoalMetric.BOOKS->GoalPeriod.YEAR.ordinal;else->GoalPeriod.CONTINUOUS.ordinal})}
            }
        }
        val builder=AlertDialog.Builder(activity).setTitle(if(old==null)"Nova meta" else "Editar meta").setView(ScrollView(activity).apply {addView(body)}).setPositiveButton("Salvar",null).setNegativeButton("Cancelar",null)
        if(entry!=null)builder.setNeutralButton("Remover"){_,_->remove(entry)}
        val dialog=builder.create()
        tracked(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if(!valid())return@setOnClickListener
            try {
                val now=System.currentTimeMillis();val m=GoalMetric.entries[metric.selectedItemPosition];val p=GoalPeriod.entries[period.selectedItemPosition]
                val books=repo.books(true);val retro=old==null && m!=GoalMetric.PURCHASE && include.isChecked
                val from=if(retro){if(p==GoalPeriod.CONTINUOUS)0L else {val day=ReadingPeriods.range(ReadingDays.at(now),ReadingPeriodUnit.valueOf(p.name)).start;SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(day)!!.time}}else now
                val goal=if(old!=null)old.copy(name=name.text.toString().trim().ifBlank {defaultName(m)},target=target.text.toString().toInt(),reward=reward.text.toString().toInt(),period=p,kind=kinds[kind.selectedItemPosition]) else ReadingGoal(name=name.text.toString().trim().ifBlank {defaultName(m)},metric=m,target=target.text.toString().toInt(),reward=reward.text.toString().toInt(),period=p,kind=kinds[kind.selectedItemPosition],createdAt=now,fromAt=from.coerceAtMost(now),baseline=if(retro)emptyMap() else books.associate {it.id to it.currentPage},excluded=if(retro)emptySet() else books.filter {it.complete}.map {it.id}.toSet())
                store.save(goal,entry?.raw);store.expanded(true);dialog.dismiss();changed()
            }catch(e:Exception){target.error=e.message ?: "Confira os valores da meta."}
        }
    }
}
