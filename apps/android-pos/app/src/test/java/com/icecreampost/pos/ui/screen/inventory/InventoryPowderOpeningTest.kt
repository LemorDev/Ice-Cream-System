package com.icecreampost.pos.ui.screen.inventory

import com.icecreampost.pos.data.local.entity.ProductEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryPowderOpeningTest {
    private val powder = ProductEntity(
        id = "ube-powder",
        name = "Ube Flavor Powder",
        category = "Ingredients",
        priceCents = 0,
        isSellable = false,
        unitsInStock = 2.0,
        updatedAt = "2026-11-17T00:00:00Z",
    )

    @Test fun `ube powder shows the opening action before pack tracking is enabled`() {
        assertTrue(powder.hasPowderOpeningAction())
    }

    @Test fun `tracked powder continues to have the action regardless of name`() {
        assertTrue(powder.copy(name = "Soft serve mix", tracksPowderPacks = true).hasPowderOpeningAction())
    }

    @Test fun `other ingredients and packaging have no powder opening action`() {
        assertFalse(powder.copy(name = "Ube syrup").hasPowderOpeningAction())
        assertFalse(powder.copy(name = "Sour cheese powder").hasPowderOpeningAction())
        assertFalse(powder.copy(productType = "packaging").hasPowderOpeningAction())
    }
}
