package br.com.viblio.share

import br.com.centralcasa.books.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfExporterTest {
    private val sampleBooks = listOf(
        LibraryBook(id = "b1", title = "O Nome do Vento", author = "Patrick Rothfuss", genre = "Fantasia", totalPages = 656, currentPage = 656, rating = 5.0, bookFormat = "physical"),
        LibraryBook(id = "b2", title = "=CMD|'/C calc'!A0", author = "+Autor", genre = "Suspense", totalPages = 343, currentPage = 130, bookFormat = "ebook"),
        LibraryBook(id = "b3", title = "Duna", author = "Frank Herbert", genre = "Ficção", totalPages = 680, currentPage = 0, bookFormat = "physical"),
    )

    @Test
    fun csvIncludesUtf8BomNeutralizesFormulasAndIncludesBookFormat() {
        val csv = ShelfExporter.toCsv(sampleBooks, emptyList())
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("Formato"))
        assertTrue(csv.contains("Físico"))
        assertTrue(csv.contains("E-book"))
        // Formula injection neutralization
        assertTrue(csv.contains("'=CMD|'/C calc'!A0"))
        assertTrue(csv.contains("'+Autor"))
        assertFalse(csv.contains("\n=CMD"))
    }

    @Test
    fun jsonExportIsPortableAndContainsBookFormatWithoutCredentials() {
        val json = ShelfExporter.toJson(sampleBooks, emptyList(), exportedAtMs = 1700000000000L)
        assertTrue(json.contains("\"bookFormat\": \"ebook\""))
        assertTrue(json.contains("\"bookFormat\": \"physical\""))
        assertFalse(json.contains("token"))
        assertFalse(json.contains("password"))
    }

    @Test
    fun resolveShelfTilesRespectsManualOrderAndFormatFilter() {
        val ordered = ShelfExporter.resolveShelfTiles(
            books = sampleBooks,
            collections = emptyList(),
            kindFilter = "book",
            formatFilter = null,
            manualOrder = listOf("b3", "b1", "b2"),
        )
        assertEquals(listOf("b3", "b1", "b2"), ordered.map { it.id })

        val physicalOnly = ShelfExporter.resolveShelfTiles(
            books = sampleBooks,
            collections = emptyList(),
            kindFilter = "all",
            formatFilter = "physical",
            manualOrder = listOf("b3", "b1", "b2"),
        )
        assertEquals(listOf("b3", "b1"), physicalOnly.map { it.id })

        val ebookOnly = ShelfExporter.resolveShelfTiles(
            books = sampleBooks,
            collections = emptyList(),
            kindFilter = "all",
            formatFilter = "ebook",
            manualOrder = emptyList(),
        )
        assertEquals(listOf("b2"), ebookOnly.map { it.id })
    }

    @Test
    fun shelfFiltersFilterByBookFormat() {
        val ebookFilter = ShelfFilters(bookFormat = "ebook")
        assertEquals(1, ebookFilter.activeCount)
        assertEquals(listOf("b2"), ebookFilter.select(sampleBooks, null).map { it.id })
    }

    @Test
    fun safeFileNameRestrictsCharactersAndExtensions() {
        assertEquals("viblio_estante_lombadas.png", ShelfExporter.safeFileName("../Viblio Estante Lombadas!", "png"))
        assertEquals("viblio_estante.csv", ShelfExporter.safeFileName("viblio_estante", "csv"))
        assertEquals("viblio_estante.json", ShelfExporter.safeFileName("viblio_estante", "json"))
    }

    @Test
    fun resolveShelfTilesExpandsAllCollectionVolumesAtManualOrderSlot() {
        val coll = CollectionTitle(id = "c1", title = "Vagabond", author = "Takehiko Inoue", kind = "manga")
        val v1 = LibraryBook(id = "v1", title = "Vagabond 1", author = "Takehiko Inoue", kind = "manga", collectionId = "c1", sequenceNumber = 1, totalPages = 220, bookFormat = "physical")
        val v2 = LibraryBook(id = "v2", title = "Vagabond 2", author = "Takehiko Inoue", kind = "manga", collectionId = "c1", sequenceNumber = 2, totalPages = 230, bookFormat = "physical")
        val v3 = LibraryBook(id = "v3", title = "Vagabond 3", author = "Takehiko Inoue", kind = "manga", collectionId = "c1", sequenceNumber = 3, totalPages = 240, bookFormat = "ebook")
        val solo = LibraryBook(id = "s1", title = "Duna", author = "Frank Herbert", kind = "book", totalPages = 680, bookFormat = "physical")

        val all = ShelfExporter.resolveShelfTiles(
            books = listOf(solo, v3, v1, v2),
            collections = listOf(coll),
            kindFilter = "all",
            formatFilter = null,
            manualOrder = listOf("c1", "s1"),
        )
        assertEquals(listOf("v1", "v2", "v3", "s1"), all.map { it.id })

        val physical = ShelfExporter.resolveShelfTiles(
            books = listOf(solo, v3, v1, v2),
            collections = listOf(coll),
            kindFilter = "all",
            formatFilter = "physical",
            manualOrder = listOf("s1", "c1"),
        )
        assertEquals(listOf("s1", "v1", "v2"), physical.map { it.id })
    }

    @Test
    fun shelfExportLayoutFitsAll350BooksWithoutTruncationInCoversAndSpines() {
        val many = (1..350).map { i ->
            ExportShelfTile(
                id = "b$i",
                title = "Livro $i",
                author = "Autor",
                cover = "",
                spineImage = "",
                totalPages = 200 + (i % 500),
                pagesKnown = true,
                isCollection = false,
                kind = "book",
                bookFormat = "physical",
            )
        }
        val coversPlan = ShelfExportLayout.planCovers(many.size)
        assertTrue(coversPlan.height <= ShelfExportLayout.SAFE_MAX_HEIGHT)
        val rowsNeeded = kotlin.math.ceil(many.size / coversPlan.cols.toDouble()).toInt()
        val lastBottom = ShelfExportLayout.HEADER_H + rowsNeeded * coversPlan.tileH + (rowsNeeded - 1) * coversPlan.gap
        assertTrue("Last cover row must fit above footer", lastBottom <= coversPlan.height - ShelfExportLayout.FOOTER_H)

        val spinesPlan = ShelfExportLayout.planSpines(many)
        val totalPlaced = spinesPlan.rows.sumOf { it.size }
        assertEquals(many.size, totalPlaced)
        assertTrue(spinesPlan.height <= ShelfExportLayout.SAFE_MAX_HEIGHT)
    }
}
