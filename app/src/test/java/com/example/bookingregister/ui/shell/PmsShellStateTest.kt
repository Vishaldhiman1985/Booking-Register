package com.example.bookingregister.ui.shell

import org.junit.Assert.*
import org.junit.Test

class PmsShellStateTest {
    @Test fun defaultScope() {
        val state = PmsShellState()
        assertEquals(PmsDestination.BOOKING, state.destination)
        assertNull(state.propertyId)
    }

    @Test fun allDestinationsRetainProperty() {
        val state = PmsShellState()
        state.updateProperties(setOf("p1", "p2"))
        assertTrue(state.selectProperty("p1"))
        PmsDestination.values().forEach {
            state.navigate(it)
            assertEquals(it, state.destination)
            assertEquals("p1", state.propertyId)
        }
    }

    @Test fun catalogueRouteIsStagingOnlyAndPreservesPreviousDestination() {
        val state = PmsShellState(PmsDestination.PURCHASE, "p1")
        assertFalse(state.openCatalogue(false))
        assertFalse(state.catalogueOpen)
        assertTrue(state.openCatalogue(true))
        assertTrue(state.catalogueOpen)
        assertEquals(PmsDestination.PURCHASE, state.destination)
        assertEquals("p1", state.propertyId)
        assertTrue(state.closeCatalogue())
        assertFalse(state.closeCatalogue())
        assertEquals(PmsDestination.PURCHASE, state.destination)
    }

    @Test fun footerNavigationClosesCatalogueWithoutChangingProperty() {
        val state = PmsShellState(PmsDestination.BOOKING, "p1")
        state.openCatalogue(true)
        state.navigate(PmsDestination.BOOKING)
        assertFalse(state.catalogueOpen)
        assertEquals("p1", state.propertyId)
    }

    @Test fun rejectUnknownProperty() {
        val state = PmsShellState()
        assertFalse(state.selectProperty("p1"))
        state.updateProperties(setOf("p1"))
        assertTrue(state.selectProperty("p1"))
        assertFalse(state.selectProperty("other"))
        assertEquals("p1", state.propertyId)
        assertTrue(state.selectProperty(null))
    }

    @Test fun removedPropertyFallsBackToAll() {
        val state = PmsShellState()
        state.updateProperties(setOf("p1"))
        state.selectProperty("p1")
        assertTrue(state.updateProperties(setOf("p2")))
        assertNull(state.propertyId)
        assertFalse(state.updateProperties(setOf("p2")))
    }

    @Test fun sameOwnerRestoresAndDifferentOwnerDoesNot() {
        val restored = PmsShellState.restore(true, "MANPOWER", "p1")
        assertEquals(PmsDestination.MANPOWER, restored.destination)
        assertFalse(restored.updateProperties(setOf("p1")))
        assertEquals("p1", restored.propertyId)
        val other = PmsShellState.restore(false, "MANPOWER", "p1")
        assertEquals(PmsDestination.BOOKING, other.destination)
        assertNull(other.propertyId)
    }

    @Test fun invalidRestoredScopeRecovers() {
        val state = PmsShellState.restore(true, "UNKNOWN", "gone")
        assertEquals(PmsDestination.BOOKING, state.destination)
        assertTrue(state.updateProperties(emptySet()))
        assertNull(state.propertyId)
    }
}
