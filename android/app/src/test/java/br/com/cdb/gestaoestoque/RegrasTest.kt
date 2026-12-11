package br.com.cdb.gestaoestoque

import br.com.cdb.gestaoestoque.data.CodigoAuxiliar
import br.com.cdb.gestaoestoque.data.Formatos
import br.com.cdb.gestaoestoque.data.ProdutoIdentificado
import br.com.cdb.gestaoestoque.data.ProdutoRepository
import br.com.cdb.gestaoestoque.inventario.ServidorApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RegrasTest {
    @Test fun quantidadeAceitaVirgulaEPonto() {
        assertEquals(1.5, Formatos.lerQuantidade("1,5")!!, 0.0)
        assertEquals(1.5, Formatos.lerQuantidade("1.5")!!, 0.0)
        assertEquals(1234.5, Formatos.lerQuantidade("1.234,5")!!, 0.0)
        assertNull(Formatos.lerQuantidade("abc"))
        assertNull(Formatos.lerQuantidade(""))
    }

    @Test fun variacoesDoEan13IncluemZeroAEsquerda() {
        val v = ProdutoRepository.variacoesCodigoBarras("7891000100103")
        assertEquals("07891000100103", v.first())
        assert("7891000100103" in v)
    }

    @Test fun eanDeExportacaoEhODaUnidade() {
        val p = ProdutoIdentificado(
            id = 10, descricao = "REFRI", codigoInterno = null, unidade = "UN", codigoLido = "17891000100100",
            codigoCorrespondente = CodigoAuxiliar("17891000100100", 10, "DUN", 12.0),
            codigos = listOf(CodigoAuxiliar("17891000100100", 10, "DUN", 12.0), CodigoAuxiliar("07891000100103", 10, "EAN", 1.0)),
        )
        assertEquals(12.0, p.fator, 0.0)
        assertEquals("07891000100103", p.eanUnitario)
    }

    @Test fun enderecoDoServidorGanhaPortaPadrao() {
        assertEquals("http://192.168.0.10:3010", ServidorApi.normalizarUrl("192.168.0.10"))
        assertEquals("http://192.168.0.10:8080", ServidorApi.normalizarUrl("http://192.168.0.10:8080/"))
    }
}
