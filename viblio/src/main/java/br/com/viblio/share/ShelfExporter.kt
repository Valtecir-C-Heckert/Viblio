package br.com.viblio.share

import br.com.centralcasa.books.*
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.util.Locale

enum class ShelfExportFormat(val label: String, val ext: String, val mime: String, val isImage: Boolean) {
    SPINES("Lombadas", "png", "image/png", true),
    COVERS("Capas", "png", "image/png", true),
    CSV("CSV", "csv", "text/csv", false),
    JSON("JSON", "json", "application/json", false),
}

data class ExportShelfTile(
    val id: String,
    val title: String,
    val author: String,
    val cover: String,
    val spineImage: String,
    val totalPages: Int,
    val pagesKnown: Boolean,
    val isCollection: Boolean,
    val kind: String,
    val bookFormat: String,
)

/**
 * Pure JVM-testable user shelf exporter producing safe CSV (with formula-injection defense),
 * portable JSON (without credentials/tokens), and manual-order-aware shelf tile lists for image renders.
 */
object ShelfExporter {
    private val prettyGson = GsonBuilder().setPrettyPrinting().serializeNulls().create()

    fun resolveShelfTiles(
        books: List<LibraryBook>,
        collections: List<CollectionTitle>,
        kindFilter: String = "all",
        formatFilter: String? = null,
        manualOrder: List<String> = emptyList(),
    ): List<ExportShelfTile> {
        val activeColls = collections.filterNot { it.archived }
        val activeCollIds = activeColls.map { it.id }.toSet()
        val activeBooks = books.filter { b ->
            !b.archived && (b.collectionId.isBlank() || b.collectionId in activeCollIds)
        }
        val byCollection = activeBooks.filter { it.collectionId.isNotBlank() }.groupBy { it.collectionId }

        data class TopSlot(val id: String, val sortKey: String, val tiles: List<ExportShelfTile>)

        fun bookTile(b: LibraryBook, fallbackCover: String = ""): ExportShelfTile = ExportShelfTile(
            id = b.id,
            title = b.title,
            author = b.author,
            cover = b.cover.ifBlank { fallbackCover },
            spineImage = b.spineImage,
            totalPages = b.totalPages,
            pagesKnown = b.pagesKnown,
            isCollection = false,
            kind = b.kind,
            bookFormat = b.bookFormat,
        )

        val slots = mutableListOf<TopSlot>()

        activeBooks
            .filter { it.collectionId.isBlank() }
            .filter { kindFilter == "all" || it.kind == kindFilter }
            .filter { formatFilter == null || it.bookFormat == formatFilter }
            .forEach { b ->
                slots.add(TopSlot(b.id, ShelfFilters.key(b.title), listOf(bookTile(b))))
            }

        activeColls
            .filter { kindFilter == "all" || it.kind == kindFilter }
            .forEach { c ->
                val allVols = byCollection[c.id].orEmpty()
                val matchingVols = allVols
                    .filter { formatFilter == null || it.bookFormat == formatFilter }
                    .sortedWith(
                        compareBy<LibraryBook> { it.sequenceNumber ?: Int.MAX_VALUE }
                            .thenBy { ShelfFilters.key(it.title) }
                            .thenBy { it.id },
                    )
                if (matchingVols.isNotEmpty()) {
                    slots.add(TopSlot(c.id, ShelfFilters.key(c.title), matchingVols.map { v -> bookTile(v, c.cover) }))
                } else if (allVols.isEmpty() && formatFilter == null) {
                    // Empty collection with no volumes yet: keep collection placeholder so nothing is lost
                    slots.add(
                        TopSlot(
                            c.id,
                            ShelfFilters.key(c.title),
                            listOf(
                                ExportShelfTile(
                                    id = c.id,
                                    title = c.title,
                                    author = c.author,
                                    cover = c.cover,
                                    spineImage = "",
                                    totalPages = 180,
                                    pagesKnown = false,
                                    isCollection = true,
                                    kind = c.kind,
                                    bookFormat = "physical",
                                ),
                            ),
                        ),
                    )
                }
            }

        val alpha = slots.sortedWith(compareBy<TopSlot> { it.sortKey }.thenBy { it.id })
        val orderedSlots = if (manualOrder.isEmpty()) {
            alpha
        } else {
            val byId = alpha.associateBy { it.id }
            ManualShelfOrder.reconcile(manualOrder, alpha.map { it.id }).mapNotNull(byId::get)
        }
        return orderedSlots.flatMap { it.tiles }
    }

    fun filterBooks(
        books: List<LibraryBook>,
        collections: List<CollectionTitle>,
        kindFilter: String = "all",
        formatFilter: String? = null,
    ): List<LibraryBook> {
        val archivedCollIds = collections.filter { it.archived }.map { it.id }.toSet()
        return books.filter { b ->
            !b.archived &&
                b.collectionId !in archivedCollIds &&
                (kindFilter == "all" || b.kind == kindFilter) &&
                (formatFilter == null || b.bookFormat == formatFilter)
        }.sortedWith(compareBy<LibraryBook> { ShelfFilters.key(it.title) }.thenBy { it.sequenceNumber ?: Int.MAX_VALUE }.thenBy { it.id })
    }

    /** Neutralizes spreadsheet formula injection (=, +, -, @, tab, CR) and applies RFC 4180 quoting. */
    fun csvCell(raw: String): String {
        val clean = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').trim()
        val safe = if (clean.isNotEmpty() && clean[0] in charArrayOf('=', '+', '-', '@', '\t')) "'$clean" else clean
        return if (safe.any { it == ',' || it == '"' || it == ';' }) {
            "\"" + safe.replace("\"", "\"\"") + "\""
        } else {
            safe
        }
    }

    fun statusLabel(book: LibraryBook): String = when {
        book.complete -> "Concluído"
        book.currentPage > 0 -> "Lendo"
        else -> "Não iniciado"
    }

    fun toCsv(
        books: List<LibraryBook>,
        collections: List<CollectionTitle>,
    ): String {
        val collById = collections.associateBy { it.id }
        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM for Excel/Sheets Portuguese accents
        sb.appendLine("Título,Autor,Tipo,Formato,Coleção/Saga,Volume,Editora,Gênero,Subgêneros,Páginas,Página atual,Status,Nota")
        books.forEach { b ->
            val collTitle = collById[b.collectionId]?.title.orEmpty()
            val sagaOrColl = collTitle.ifBlank { b.saga }
            val cols = listOf(
                b.title,
                b.author,
                CollectionKinds.singular(b.kind),
                LibraryBook.formatLabel(b.bookFormat),
                sagaOrColl,
                b.sequenceNumber?.toString().orEmpty(),
                b.publisher,
                b.genre,
                b.selectedSubgenres.joinToString("; "),
                if (b.pagesKnown) b.totalPages.toString() else "",
                b.currentPage.toString(),
                statusLabel(b),
                b.rating?.let { String.format(Locale("pt", "BR"), "%.1f", it) }.orEmpty(),
            )
            sb.appendLine(cols.joinToString(",") { csvCell(it) })
        }
        return sb.toString()
    }

    fun toJson(
        books: List<LibraryBook>,
        collections: List<CollectionTitle>,
        sessions: List<ReadingSession> = emptyList(),
        dates: List<ReadingDate> = emptyList(),
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val bookIds = books.map { it.id }.toSet()
        val collIds = books.mapNotNull { it.collectionId.takeIf(String::isNotBlank) }.toSet()
        val relevantColls = collections.filter { !it.archived && it.id in collIds }

        val root = JsonObject().apply {
            addProperty("source", "Viblio")
            addProperty("formatVersion", 1)
            addProperty("exportedAt", exportedAtMs)
        }

        val booksArr = JsonArray()
        books.forEach { b ->
            booksArr.add(
                JsonObject().apply {
                    addProperty("id", b.id)
                    addProperty("title", b.title)
                    addProperty("author", b.author)
                    addProperty("kind", b.kind)
                    addProperty("bookFormat", b.bookFormat)
                    addProperty("publisher", b.publisher)
                    addProperty("genre", b.genre)
                    add("subgenres", JsonArray().apply { b.selectedSubgenres.forEach(::add) })
                    addProperty("saga", b.saga)
                    if (b.sequenceNumber != null) addProperty("sequenceNumber", b.sequenceNumber) else add("sequenceNumber", JsonNull.INSTANCE)
                    addProperty("collectionId", b.collectionId)
                    if (b.pagesKnown) addProperty("totalPages", b.totalPages) else add("totalPages", JsonNull.INSTANCE)
                    addProperty("currentPage", b.currentPage)
                    addProperty("status", statusLabel(b))
                    addProperty("complete", b.complete)
                    if (b.rating != null) addProperty("rating", b.rating) else add("rating", JsonNull.INSTANCE)
                    addProperty("updatedAt", b.updatedAt)
                },
            )
        }
        root.add("books", booksArr)

        val collsArr = JsonArray()
        relevantColls.forEach { c ->
            collsArr.add(
                JsonObject().apply {
                    addProperty("id", c.id)
                    addProperty("title", c.title)
                    addProperty("author", c.author)
                    addProperty("kind", c.kind)
                    addProperty("publisher", c.publisher)
                    addProperty("genre", c.genre)
                    if (c.rating != null) addProperty("rating", c.rating) else add("rating", JsonNull.INSTANCE)
                },
            )
        }
        root.add("collections", collsArr)

        val sessionsArr = JsonArray()
        sessions.filter { it.bookId in bookIds }.forEach { s ->
            sessionsArr.add(
                JsonObject().apply {
                    addProperty("id", s.id)
                    addProperty("bookId", s.bookId)
                    addProperty("startedAt", s.startedAt)
                    addProperty("finishedAt", s.finishedAt)
                    addProperty("durationMs", s.durationMs)
                    addProperty("startPage", s.startPage)
                    addProperty("endPage", s.endPage)
                    if (s.readingDay != null) addProperty("readingDay", s.readingDay) else add("readingDay", JsonNull.INSTANCE)
                },
            )
        }
        root.add("sessions", sessionsArr)

        val datesArr = JsonArray()
        dates.filter { it.bookId in bookIds }.forEach { d ->
            datesArr.add(
                JsonObject().apply {
                    addProperty("bookId", d.bookId)
                    addProperty("day", d.day)
                },
            )
        }
        root.add("readingDates", datesArr)

        return prettyGson.toJson(root)
    }

    fun safeFileName(slug: String, ext: String): String {
        val cleanExt = when (ext.lowercase(Locale.US)) {
            "csv" -> "csv"
            "json" -> "json"
            "pdf" -> "pdf"
            else -> "png"
        }
        val stem = slug.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]"), "_")
            .trim('_')
            .ifBlank { "viblio_estante" }
            .take(56)
        return "$stem.$cleanExt"
    }
}
