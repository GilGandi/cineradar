package com.gilgandi.appfilmes.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AgeLabelTest {
    private fun label(cert: String?) = Title(jwId = "tm1", kind = Kind.MOVIE, title = "Filme", ageCertification = cert).ageLabel

    @Test fun `classificacao brasileira e autoclassificacao`() {
        assertEquals("14 anos", label("14"))
        assertEquals("16 anos", label("A16"))
        assertEquals("14 anos", label("Not recommended for ages under 14"))
        assertEquals("12 anos", label("e 12"))
        listOf("L", "AL", "Livre").forEach { assertEquals(it, "Livre", label(it)) }
    }

    @Test fun `sem classificacao ou com codigo de outro pais fica sem rotulo`() {
        listOf(null, "", "ER", "PG-13").forEach { assertEquals(it, null, label(it)) }
    }
}
