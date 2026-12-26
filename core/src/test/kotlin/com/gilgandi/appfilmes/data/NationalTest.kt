package com.gilgandi.appfilmes.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NationalTest {
    @Test fun `producao so do Brasil e nacional`() {
        assertTrue(isNational(listOf("BR"), "Enfim Sós"))
        assertTrue(isNational(listOf("BR"), "The Brazilian Film"))
        assertTrue(isNational(listOf("BR"), null))
    }

    @Test fun `com tres paises ou mais, o titulo precisa parecer portugues`() {
        val many = listOf("BR", "FR", "US", "GB")
        listOf("Ad Astra", "Paper Tiger", "Rosebush Pruning").forEach { assertFalse(it, isNational(many, it)) }
        listOf("O Agente Secreto", "Cidade de Deus", "Ronaldinho Gaúcho", "MasterChef Brasil").forEach { assertTrue(it, isNational(many, it)) }
        assertTrue(isNational(listOf("BR", "FR"), "Bacurau"))
    }

    @Test fun `sem pais informado nao e nacional`() {
        assertFalse(isNational(emptyList(), "Remembrance"))
        assertFalse(isNational(listOf("US"), "Poser"))
    }

    @Test fun `coproducao depende da lingua do titulo original`() {
        listOf("A Margem do Rio", "Marcha das Onças", "Pele de Vidro", "Cidade de Deus: A Luta Não Para", "Bake Off Brasil: Mão na Massa")
            .forEach { assertTrue(it, isNational(listOf("BR", "US"), it)) }
        listOf(
            "The Take", "Bring Me the Horizon: L.I.V.E. in São Paulo", "Ronnie Biggs: No One is Innocent",
            "Miraculous: Les aventures de Ladybug et Chat Noir",
        ).forEach { assertFalse(it, isNational(listOf("BR", "US"), it)) }
    }
}
