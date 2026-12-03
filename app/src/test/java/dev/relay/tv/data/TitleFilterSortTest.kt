package dev.relay.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TitleFilterSortTest {
    private data class Item(
        val id: Int,
        val cat: String,
        val lang: String,
        val added: Long,
        val rating: Double,
        val name: String,
        val age: Int = 12,
    )

    private val items = listOf(
        Item(1, "c1", "en", added = 100, rating = 6.0, name = "Zebra", age = 6),
        Item(2, "c1", "hi", added = 300, rating = 9.0, name = "Alpha", age = 12),
        Item(3, "c1", "en", added = 200, rating = 8.0, name = "Beta", age = 12),
        Item(4, "c2", "en", added = 500, rating = 9.9, name = "Other Cat", age = 12),
    )

    private val src = object : TitleSource<Item> {
        override val byAdded = items.sortedByDescending { it.added }
        override val byRating = items.sortedByDescending { it.rating }
        override val byName = items.sortedBy { it.name }
        override fun inCategory(cat: String) = items.filter { it.cat == cat }
        override fun byId(id: Int) = items.firstOrNull { it.id == id }
        override fun lang(id: Int) = items.firstOrNull { it.id == id }?.lang
        override fun minAge(t: Item) = t.age
        override fun id(t: Item) = t.id
        override fun category(t: Item) = t.cat
        override fun addedAt(t: Item) = t.added
        override fun rating(t: Item) = t.rating
        override fun titleName(t: Item) = t.name
    }

    @Test
    fun sortAndLanguageFilterApplyInsideCategoryWithoutLeakingOtherCategories() {
        val qTop = TitleQuery(
            selection = TitleSelection.Category("c1"),
            blockedCats = emptySet(),
            hiddenCats = emptySet(),
            langOrder = emptyList(),
            langFilter = "en",
            sort = TitleSort.TOP,
        )
        assertEquals(listOf(3, 1), buildTitleList(src, qTop).map { it.id })

        val qRecent = qTop.copy(langFilter = null, sort = TitleSort.RECENT)
        assertEquals(listOf(2, 3, 1), buildTitleList(src, qRecent).map { it.id })

        val qName = qTop.copy(langFilter = null, sort = TitleSort.NAME)
        assertEquals(listOf(2, 3, 1), buildTitleList(src, qName).map { it.id })
    }

    @Test
    fun clearingUserFiltersKeepsKidsAgeBandIntact() {
        val cleared = TitleQuery(
            selection = TitleSelection.Recent,
            blockedCats = emptySet(),
            hiddenCats = emptySet(),
            langOrder = emptyList(),
            langFilter = null,
            kindFilter = null,
            dubbedOnly = false,
            kidsAge = 12,
            ageFrom = 7,
            sort = TitleSort.DEFAULT,
        )
        // Item 1 (age 6) is below ageFrom=7, Item 4 (c2) and Items 2,3 (age 12) remain.
        assertEquals(listOf(4, 2, 3), buildTitleList(src, cleared).map { it.id })
    }
}
