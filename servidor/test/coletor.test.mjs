import test from 'node:test';
import assert from 'node:assert/strict';
import { gerarArquivo, lerArquivo, FORMATOS } from '../src/coletor.mjs';

const itens = [
  { produtoId: 6477, descricao: 'ARROZ BRISA 5KG', ean: '7896444190451', quantidade: 35 },
  { produtoId: 1688, descricao: 'QUEIJO KG', ean: '2000016880000', quantidade: 1.572 },
  { produtoId: 99, descricao: 'SEM EAN', ean: null, quantidade: 3 },
];

test('Cypher Tipo 01: EAN com 14 dígitos (zeros à esquerda) ; quantidade com 4 decimais e ponto', () => {
  const r = gerarArquivo('CYPHER_T1', itens);
  assert.equal(r.conteudo, '07896444190451;35.0000\r\n02000016880000;1.5720\r\n');
  assert.equal(r.naoExportados.length, 1);
  assert.equal(r.naoExportados[0].produtoId, 99);
});

test('Compex PT-20: C|EAN14|quantidade com 3 decimais', () => {
  const r = gerarArquivo('COMPEX_PT20', itens.slice(0, 2));
  assert.equal(r.conteudo, 'C|07896444190451|35.000\r\nC|02000016880000|1.572\r\n');
});

test('Padrão Programado: sem decimais; produto fracionado não é exportado (não arredonda estoque)', () => {
  const r = gerarArquivo('PADRAO_PROGRAMADO', itens.slice(0, 2));
  assert.equal(r.conteudo, '07896444190451;35;\r\n');
  assert.match(r.naoExportados[0].motivo, /casas decimais/);
});

test('Não arredonda quantidade com mais casas do que o layout', () => {
  const r = gerarArquivo('COMPEX_PT20', [{ produtoId: 1, ean: '789', quantidade: 1.2345 }]);
  assert.equal(r.linhas.length, 0);
});

test('Mesmo código de barras em dois produtos: o segundo não entra (sem duplicidade)', () => {
  const r = gerarArquivo('CYPHER_T1', [
    { produtoId: 1, ean: '789', quantidade: 1 },
    { produtoId: 2, ean: '0789', quantidade: 2 },
  ]);
  assert.equal(r.linhas.length, 1);
  assert.match(r.naoExportados[0].motivo, /mesmo código de barras/);
});

test('Produto repetido na consolidação é erro interno (nunca gera linha dupla)', () => {
  assert.throws(() => gerarArquivo('CYPHER_T1', [{ produtoId: 1, ean: '1', quantidade: 1 }, { produtoId: 1, ean: '1', quantidade: 1 }]));
});

test('Leitura de volta confere com o gerado, em todos os formatos', () => {
  for (const id of Object.keys(FORMATOS)) {
    const base = [{ produtoId: 1, ean: '7891000100103', quantidade: 12 }, { produtoId: 2, ean: '78912345', quantidade: 3 }];
    const r = gerarArquivo(id, base);
    const lido = lerArquivo(id, r.conteudo);
    assert.deepEqual(lido.map((l) => l.quantidade), [12, 3]);
    assert.deepEqual(lido.map((l) => l.ean), ['07891000100103', '00000078912345']);
  }
});
