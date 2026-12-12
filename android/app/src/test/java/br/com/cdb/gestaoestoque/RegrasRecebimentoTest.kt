package br.com.cdb.gestaoestoque

import br.com.cdb.gestaoestoque.recebimento.ItemConferencia
import br.com.cdb.gestaoestoque.recebimento.ItemNotaFiscalVf
import br.com.cdb.gestaoestoque.recebimento.NotaFiscalVf
import br.com.cdb.gestaoestoque.recebimento.RegrasRecebimento
import br.com.cdb.gestaoestoque.recebimento.StatusItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RegrasRecebimentoTest {

    private val hoje = LocalDate.of(2026, 12, 12)

    @Test
    fun consultaDeNotasPeloQueFoiDigitado() {
        assertEquals("tipoDeOperacao==ENTRADA;dataEmissao=ge=2026-11-12", RegrasRecebimento.consultaNotas("", hoje))
        assertEquals("tipoDeOperacao==ENTRADA;numeroNota==*804826*", RegrasRecebimento.consultaNotas("804826", hoje))
        assertEquals("tipoDeOperacao==ENTRADA;numeroNota==*1798*", RegrasRecebimento.consultaNotas("0001798", hoje))
        // CNPJ com ou sem pontuação
        assertEquals("tipoDeOperacao==ENTRADA;documentoDaPessoa==75315333026507", RegrasRecebimento.consultaNotas("75.315.333/0265-07", hoje))
        assertEquals("tipoDeOperacao==ENTRADA;documentoDaPessoa==75315333026507", RegrasRecebimento.consultaNotas("75315333026507", hoje))
        // Chave de acesso lida no código de barras do DANFE
        val chave = "22261275315333026507550010008048261752527304"
        assertEquals("tipoDeOperacao==ENTRADA;chaveDaNfe==$chave", RegrasRecebimento.consultaNotas(chave, hoje))
        // Fornecedor: uma condição por palavra (a API não aceita curinga no meio)
        assertEquals(
            "tipoDeOperacao==ENTRADA;descricaoDaPessoa==*distribuidora*;descricaoDaPessoa==*medeiros*",
            RegrasRecebimento.consultaNotas("  distribuidora   medeiros ", hoje),
        )
        // Caracteres especiais do FIQL são removidos
        assertEquals("tipoDeOperacao==ENTRADA;descricaoDaPessoa==*NESTLE*", RegrasRecebimento.consultaNotas("NESTLE;(*)", hoje))
    }

    @Test
    fun itensDaNotaViramUnidadesPrevistas() {
        val nota = NotaFiscalVf(
            id = 22771, numeroNota = "804826",
            itens = listOf(
                ItemNotaFiscalVf(id = 37390, produtoId = 1097, produtoDescricao = "OLEO SOJA SOYA 900ML", sequencial = 1, unidadeDeMedida = "UN", quantidadeDeItensNaUnidade = 20.0, quantidade = 20.0, valorDaEmbalagem = 159.8),
                // item não cadastrado: sem produto, sem descrição e com 0 itens por embalagem
                ItemNotaFiscalVf(id = 35542, sequencial = 2, quantidadeDeItensNaUnidade = 0.0, quantidade = 1.0, ncm = "40139000"),
            ),
        )
        val itens = RegrasRecebimento.itensParaConferencia(nota, mapOf(1097L to listOf("07891107101621")))
        assertEquals(400.0, itens[0].previsto, 0.0)
        assertEquals("07891107101621", itens[0].ean)
        assertEquals("1097", itens[0].codigoInterno)
        assertTrue(itens[0].cadastrado)
        assertEquals(1.0, itens[1].previsto, 0.0)
        assertEquals(1.0, itens[1].itensPorEmbalagem, 0.0)
        assertFalse(itens[1].cadastrado)
        assertNull(itens[1].descricao)
    }

    @Test
    fun statusEResumo() {
        assertEquals(StatusItem.OK, RegrasRecebimento.status(10.0, 10.0))
        assertEquals(StatusItem.PENDENTE, RegrasRecebimento.status(10.0, 0.0))
        assertEquals(StatusItem.PARCIAL, RegrasRecebimento.status(10.0, 3.0))
        assertEquals(StatusItem.EXCESSO, RegrasRecebimento.status(10.0, 11.0))
        assertEquals(StatusItem.OK, RegrasRecebimento.status(0.322, 0.322))
        val r = RegrasRecebimento.resumir(
            listOf(
                ItemConferencia(sequencial = 1, previsto = 400.0, conferido = 400.0, itensPorEmbalagem = 20.0, valorUnitario = 159.8),
                ItemConferencia(sequencial = 2, previsto = 12.0, conferido = 10.0, valorUnitario = 6.0),
                ItemConferencia(sequencial = 3, previsto = 10.0, conferido = 13.0, valorUnitario = 2.0),
                ItemConferencia(sequencial = 1000, previsto = 0.0, conferido = 2.0, foraDaNota = true),
                ItemConferencia(sequencial = 4, previsto = 5.0, conferido = 0.0, cadastrado = false),
            ),
        )
        assertEquals(1, r.ok)
        assertEquals(1, r.parciais)
        assertEquals(1, r.pendentes)
        assertEquals(2, r.excesso)
        assertEquals(1, r.foraDaNota)
        assertEquals(1, r.naoCadastrados)
        assertEquals(7.0, r.faltante, 0.0)
        assertEquals(5.0, r.excedente, 0.0)
        assertEquals(12.0, r.valorFaltante, 0.001)
        assertEquals(4, r.divergencias)
        assertFalse(r.confere)
    }

    @Test
    fun codigoLidoEncontraOItem() {
        val itens = listOf(
            ItemConferencia(sequencial = 1, produtoId = 1097, descricao = "OLEO", eans = listOf("07891107101621", "17891107101628")),
            ItemConferencia(sequencial = 2, produtoId = 3405, descricao = "MAGGI", ean = "7891000026182"),
            ItemConferencia(sequencial = 3, descricaoXml = "MORTADELA", eanXml = "7890000000001", codigoFornecedor = "M123", cadastrado = false),
        )
        // EAN-13 lido sem o zero que o VF grava (14 dígitos)
        assertEquals(listOf(1), RegrasRecebimento.itensDoCodigo(itens, "7891107101621").map { it.sequencial })
        // Caixa (DUN-14) também identifica o item
        assertEquals(listOf(1), RegrasRecebimento.itensDoCodigo(itens, "17891107101628").map { it.sequencial })
        assertEquals(listOf(2), RegrasRecebimento.itensDoCodigo(itens, "07891000026182").map { it.sequencial })
        // Item não cadastrado: pelo EAN do XML ou pela referência do fornecedor
        assertEquals(listOf(3), RegrasRecebimento.itensDoCodigo(itens, "7890000000001").map { it.sequencial })
        assertEquals(listOf(3), RegrasRecebimento.itensDoCodigo(itens, "m123").map { it.sequencial })
        // Código do produto (ID)
        assertEquals(listOf(2), RegrasRecebimento.itensDoCodigo(itens, "3405").map { it.sequencial })
        assertTrue(RegrasRecebimento.itensDoCodigo(itens, "7899999999999").isEmpty())
        // Filtro de texto da lista
        assertTrue(RegrasRecebimento.combina(itens[2], "morta"))
        assertFalse(RegrasRecebimento.combina(itens[1], "morta"))
    }

    @Test
    fun leXmlDaNfe() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <nfeProc xmlns="http://www.portalfiscal.inf.br/nfe" versao="4.00">
              <NFe><infNFe Id="NFe22261275315333026507550010008048261752527304" versao="4.00">
                <ide><nNF>804826</nNF></ide>
                <emit><CNPJ>75315333026507</CNPJ><xNome>ATACADAO S.A.</xNome></emit>
                <det nItem="1"><prod><cProd>12345</cProd><cEAN>17891107101628</cEAN><xProd>OLEO SOJA SOYA 900ML CX 20</xProd><uCom>CX</uCom><qCom>20.0000</qCom>
                  <cEANTrib>7891107101621</cEANTrib><uTrib>UN</uTrib><qTrib>400.0000</qTrib></prod></det>
                <det nItem="2"><prod><cProd>M123</cProd><cEAN>SEM GTIN</cEAN><xProd>MORTADELA FATIADA</xProd><uCom>KG</uCom><qCom>1.2500</qCom>
                  <cEANTrib>SEM GTIN</cEANTrib><uTrib>KG</uTrib><qTrib>1.2500</qTrib></prod></det>
              </infNFe></NFe>
            </nfeProc>"""
        val n = RegrasRecebimento.lerXml(xml.toByteArray())
        assertEquals("22261275315333026507550010008048261752527304", n.chave)
        assertEquals("804826", n.numero)
        assertEquals("ATACADAO S.A.", n.emitente)
        assertEquals(2, n.itens.size)
        assertEquals("17891107101628", n.itens[0].ean)
        assertEquals("7891107101621", n.itens[0].eanTributavel)
        assertEquals(400.0, n.itens[0].quantidadeTributavel!!, 0.0)
        assertNull(n.itens[1].ean) // "SEM GTIN"
        val envio = RegrasRecebimento.itensXmlParaEnvio(n)
        assertEquals("7891107101621", envio[0].ean) // EAN da unidade (tributável) preferido
        assertEquals("M123", envio[1].codigoFornecedor)
    }

    @Test(expected = IllegalArgumentException::class)
    fun xmlInvalidoERecusado() {
        RegrasRecebimento.lerXml("isto não é xml".toByteArray())
    }

    @Test
    fun formatacao() {
        assertEquals("75.315.333/0265-07", RegrasRecebimento.cnpj("75315333026507"))
        assertEquals("2226 1275", RegrasRecebimento.chave("22261275"))
        assertTrue(RegrasRecebimento.jaLancadaNoErp("EFETIVADA"))
        assertFalse(RegrasRecebimento.jaLancadaNoErp("PENDENTE_ENTREGA"))
    }
}
