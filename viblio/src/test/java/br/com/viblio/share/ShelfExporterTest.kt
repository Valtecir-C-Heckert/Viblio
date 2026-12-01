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
}
