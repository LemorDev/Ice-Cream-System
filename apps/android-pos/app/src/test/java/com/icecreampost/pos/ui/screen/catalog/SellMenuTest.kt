package com.icecreampost.pos.ui.screen.catalog

import com.icecreampost.pos.data.local.entity.ProductEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SellMenuTest {
    @Test
    fun `fries and soda pickers combine configured and legacy flavor products`() {
        val cheese = product("cheese", "Potato Fries Combo", menuGroup = "Potato Fries Combo", flavor = "Sour Cheese")
        val cream = product("cream", "Potato Fries Combo - Sour Cream")
        val coke = product("coke", "Soda Float (Coca-Cola)")
        val sprite = product("sprite", "Sprite Float", menuGroup = "Soda Float", flavor = "Sprite")
        val sodaBase = product("soda-base", "Soda Floats")
        val tiles = sellMenuTiles(listOf(cheese, cream, coke, sprite, sodaBase), setOf("cheese", "soda-base"))

        assertEquals(listOf("Potato Fries Combo", "Soda Float"), tiles.map { it.title })
        assertTrue(tiles.all { it.needsPicker })
        assertEquals(listOf("Sour Cheese", "Sour Cream"), tiles[0].options.map { it.flavor })
        assertEquals(listOf("Coke", "Sprite"), tiles[1].options.map { it.flavor })
        assertTrue(tiles.all { it.missingFlavors.isEmpty() })
        assertSame(cream, tiles[0].options[1].product)
        assertSame(coke, tiles[1].options[0].product)
    }

    @Test
    fun `small and medium cone twirls each offer their own three flavors`() {
        val products = listOf("Small", "Medium").flatMap { size ->
            listOf("Vanilla", "Ube", "Mix").map { flavor ->
                product("$size-$flavor", "$size Ice Cream Twirl - $flavor",
                    menuGroup = "Cone Twirl", flavor = flavor, coneSize = size)
            }
        } + product("small-base", "Small Ice Cream Twirl")
        val tiles = sellMenuTiles(products, products.map { it.id }.toSet())

        assertEquals(listOf("Small Cone Twirl", "Medium Cone Twirl"), tiles.map { it.title })
        for (tile in tiles) {
            assertTrue(tile.requiresFlavor)
            assertEquals(listOf("Vanilla", "Ube", "Mix"), tile.options.map { it.flavor })
            assertEquals(1, tile.options.map { it.product.servingSize }.distinct().size)
            assertTrue(tile.options.all { it.size == null })
        }
    }

    @Test
    fun `ordinary products stay one tap and unavailable flavor records stay out`() {
        val sundae = product("sundae", "Chocolate Sundae", flavor = "Chocolate")
        val plain = product("plain", "Soft Serve", menuGroup = "Soft Serve", coneSize = "Large")
        val coke = product("coke", "Soda Float Coke")
        val raw = product("raw", "Soda Float Sprite").copy(isSellable = false, productType = "raw")
        val deleted = product("deleted", "Soda Float Sprite").copy(deletedAt = "2026-11-17")
        val otherStall = product("other", "Soda Float Sprite").copy(stallId = "other")
        val tiles = sellMenuTiles(listOf(sundae, plain, coke, raw, deleted, otherStall), setOf("sundae", "plain", "coke"))

        assertFalse(tiles[0].needsPicker)
        assertFalse(tiles[1].needsPicker)
        assertTrue(tiles[2].needsPicker)
        assertEquals(listOf("coke"), tiles[2].options.map { it.product.id })
        assertEquals(listOf("Sprite"), tiles[2].missingFlavors)
    }

    @Test
    fun `legacy base items require flavor setup before they can be added`() {
        val bases = listOf("Potato Fries Combo", "Soda Floats", "Small Ice Cream Twirl", "Medium Cone Twirl")
            .mapIndexed { index, name -> product("base-$index", name) }
        val tiles = sellMenuTiles(bases, bases.map { it.id }.toSet())

        assertEquals(listOf("Potato Fries Combo", "Soda Float", "Small Cone Twirl", "Medium Cone Twirl"), tiles.map { it.title })
        assertTrue(tiles.all { it.needsPicker && it.options.isEmpty() })
        assertEquals(listOf("Sour Cheese", "Sour Cream"), tiles[0].missingFlavors)
        assertEquals(listOf("Coke", "Sprite"), tiles[1].missingFlavors)
        assertEquals(listOf("Vanilla", "Ube", "Mix"), tiles[2].missingFlavors)
        assertEquals(listOf("Vanilla", "Ube", "Mix"), tiles[3].missingFlavors)
    }

    private fun product(
        id: String,
        name: String,
        menuGroup: String? = null,
        flavor: String? = null,
        coneSize: String? = null,
    ) = ProductEntity(
        id = id,
        name = name,
        category = "Menu",
        priceCents = 4_000,
        unitsInStock = 8.0,
        updatedAt = "2026-11-17",
        menuGroup = menuGroup,
        servingType = when {
            coneSize != null -> "cone"
            menuGroup != null -> "other"
            else -> null
        },
        servingSize = coneSize,
        flavorName = flavor,
    )
}
