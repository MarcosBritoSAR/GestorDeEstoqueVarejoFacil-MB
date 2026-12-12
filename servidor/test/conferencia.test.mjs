// Testes do módulo de Recebimento (conferência de notas fiscais), pelo HTTP real do servidor.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { carregarConfig } from '../src/config.mjs';
import { criarAplicacao } from '../src/app.mjs';
import { abrirBanco } from '../src/db.mjs';
import { resumir, statusItem } from '../src/conferencia.mjs';

function novoAmbiente(extra = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'conferencia-teste-'));
  const config = carregarConfig({ PASTA_DADOS: dir, PORTA: '0', HOST: '127.0.0.1', MODO_TESTE: '1', ADMIN_VAREJO_USUARIO_IDS: '4', BACKUP_MINUTOS: '0', ...extra });
  return { dir, config };
}

async function subir(amb) {
  const app = criarAplicacao(amb.config, { info() {}, error() {} });
  const end = await app.ouvir();
  return { app, base: `http://127.0.0.1:${end.port}` };
}

async function chamar(base, metodo, caminho, corpo, token) {
  const r = await fetch(base + caminho, {
    method: metodo,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: corpo ? JSON.stringify(corpo) : undefined,
  });
  const texto = await r.text();
  let json = null;
  try { json = JSON.parse(texto); } catch { /* */ }
  return { status: r.status, json, texto };
}

async function entrar(base, id, nome, dispositivo) {
  const r = await chamar(base, 'POST', '/api/sessao', { tokenVarejo: `TESTE:${id}:${nome}`, dispositivoId: dispositivo, dispositivoNome: `Celular ${dispositivo}` });
  assert.equal(r.status, 200, r.texto);
  return r.json.token;
}

let seq = 0;
const uuid = () => `ev-${process.pid}-${Date.now()}-${++seq}-${Math.random().toString(36).slice(2, 8)}`;

// Nota no formato que o app monta a partir de GET /v1/compra/notas-fiscais (dados reais da nota 804826, ATACADAO).
const NOTA = {
  id: 22771, numeroNota: '804826', serie: '1', chave: '22261275315333026507550010008048261752527304',
  fornecedorId: 30, fornecedor: 'ATACADAO S.A.', cnpj: '75315333026507', dataEmissao: '2026-12-11', situacao: 'PENDENTE_ENTREGA', valorTotal: 3196,
};
const ITENS = [
  // 20 caixas com 20 = 400 unidades
  { sequencial: 1, itemVfId: 37390, produtoId: 1097, descricao: 'OLEO SOJA SOYA 900ML', ean: '7891107101621', eans: ['7891107101621'], unidade: 'UN', qtdEmbalagens: 20, itensPorEmbalagem: 20, valorUnitario: 159.8 },
  { sequencial: 2, produtoId: 3405, descricao: 'MAGGI SOPAO SP COSTE', ean: '7891000026182', qtdEmbalagens: 12, itensPorEmbalagem: 1, valorUnitario: 6.04 },
  // item não cadastrado no VF (sem produtoId, sem descrição na API)
  { sequencial: 3, produtoId: null, descricao: null, ncm: '16010000', qtdEmbalagens: 10, itensPorEmbalagem: 0, valorUnitario: 15.8, cadastrado: false },
];

test('regras de status e resumo', () => {
  assert.equal(statusItem(10, 10), 'OK');
  assert.equal(statusItem(10, 0), 'PENDENTE');
  assert.equal(statusItem(10, 4), 'PARCIAL');
  assert.equal(statusItem(10, 12), 'EXCESSO');
  assert.equal(statusItem(0, 1), 'EXCESSO');
  assert.equal(statusItem(1.25, 1.25), 'OK');
  const r = resumir([
    { previsto: 400, conferido: 400, itens_por_embalagem: 20, valor_unitario: 159.8 },
    { previsto: 12, conferido: 10, itens_por_embalagem: 1, valor_unitario: 6 },
    { previsto: 10, conferido: 13, itens_por_embalagem: 1, valor_unitario: 2 },
    { previsto: 5, conferido: 0 },
  ]);
  assert.equal(r.ok, 1);
  assert.equal(r.parciais, 1);
  assert.equal(r.excesso, 1);
  assert.equal(r.pendentes, 1);
  assert.equal(r.faltante, 7);
  assert.equal(r.excedente, 3);
  assert.equal(r.valorFaltante, 12);
  assert.equal(r.valorExcedente, 6);
  assert.equal(r.divergencias, 3);
  assert.equal(r.confere, false);
});

test('fluxo completo: iniciar, trava, somar, idempotência, divergência, finalizar, imutável, reabrir', async () => {
  const amb = novoAmbiente();
  const { app, base } = await subir(amb);
  try {
    const ana = await entrar(base, 21, 'ANA CONFERENTE', 'cel-01');
    const bia = await entrar(base, 22, 'BIA', 'cel-02');
    const admin = await entrar(base, 4, 'BRITO', 'cel-admin');

    let r = await chamar(base, 'POST', '/api/conferencias', { nota: NOTA, itens: ITENS }, ana);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.criada, true);
    const id = r.json.conferencia.id;
    assert.equal(r.json.conferencia.iniciadaPor, 'ANA CONFERENTE'); // responsável vem da sessão (VF /v1/eumesmo)
    assert.equal(r.json.itens.length, 3);
    assert.equal(r.json.itens[0].previsto, 400);
    assert.equal(r.json.itens[2].previsto, 10); // itensPorEmbalagem 0 vale como 1
    assert.equal(r.json.itens[2].cadastrado, false);
    assert.equal(r.json.resumo.pendentes, 3);

    // Outra pessoa não entra na mesma nota (trava)
    r = await chamar(base, 'POST', '/api/conferencias', { nota: NOTA, itens: ITENS }, bia);
    assert.equal(r.status, 409);
    assert.equal(r.json.codigo, 'TRAVADA');
    assert.equal(r.json.trava.usuario, 'ANA CONFERENTE');

    // Situação para a lista de notas do app
    r = await chamar(base, 'GET', '/api/conferencias/situacao?notas=22771,999', null, bia);
    assert.equal(r.json.notas.length, 1);
    assert.equal(r.json.notas[0].status, 'ABERTA');

    // Quantidades: 200 + 150 + 50 = 400 (confere)
    const u1 = uuid();
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: u1, sequencial: 1, tipo: 'SOMA', quantidade: 200, codigoLido: '7891107101621' }] }, ana);
    assert.equal(r.json.resultados[0].status, 'gravada');
    assert.equal(r.json.resultados[0].conferido, 200);
    assert.equal(r.json.resultados[0].statusItem, 'PARCIAL');
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [
      { uuid: uuid(), sequencial: 1, quantidade: 150 },
      { uuid: uuid(), sequencial: 1, quantidade: 50 },
    ] }, ana);
    assert.equal(r.json.resultados[1].conferido, 400);
    assert.equal(r.json.resultados[1].statusItem, 'OK');

    // Reenvio após queda de rede: o mesmo uuid não soma de novo
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: u1, sequencial: 1, quantidade: 200 }] }, ana);
    assert.equal(r.json.resultados[0].status, 'duplicada');
    assert.equal(r.json.resultados[0].conferido, 400);

    // Item 2: 13 de 12 (excesso), depois corrigido para 10 (falta)
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), sequencial: 2, quantidade: 13 }] }, ana);
    assert.equal(r.json.resultados[0].statusItem, 'EXCESSO');
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), sequencial: 2, tipo: 'DEFINIR', quantidade: 10 }] }, ana);
    assert.equal(r.json.resultados[0].conferido, 10);

    // Validações
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [
      { uuid: uuid(), sequencial: 2, quantidade: 0 },
      { uuid: 'x', sequencial: 2, quantidade: 1 },
      { uuid: uuid(), sequencial: 77, quantidade: 1 },
      { uuid: uuid(), sequencial: 2, quantidade: -50 },
    ] }, ana);
    assert.deepEqual(r.json.resultados.map((x) => x.status), ['invalida', 'invalida', 'invalida', 'invalida']);

    // Produto lido que não está na nota vira item "fora da nota"
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), quantidade: 2, extra: { produtoId: 6477, descricao: 'CAFE TESTE', ean: '7896444190451' } }] }, ana);
    assert.equal(r.json.resultados[0].status, 'gravada');
    assert.ok(r.json.resultados[0].sequencial >= 1000);
    // e o mesmo produto, de novo, soma no mesmo item extra
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), quantidade: 1, extra: { produtoId: 6477 } }] }, ana);
    assert.equal(r.json.resultados[0].conferido, 3);
    // produto que ESTÁ na nota, lido como extra, cai no item da nota
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), quantidade: 1, extra: { produtoId: 3405 } }] }, ana);
    assert.equal(r.json.resultados[0].sequencial, 2);
    assert.equal(r.json.resultados[0].conferido, 11);

    // XML completa o item não cadastrado; chave errada é recusada
    r = await chamar(base, 'POST', `/api/conferencias/${id}/xml`, { chave: '1'.repeat(44), itens: [{ sequencial: 3, descricao: 'X' }] }, ana);
    assert.equal(r.status, 422);
    r = await chamar(base, 'POST', `/api/conferencias/${id}/xml`, { chave: NOTA.chave, itens: [{ sequencial: 3, descricao: 'MORTADELA FATIADA KG', ean: '7890000000001', unidade: 'KG', codigoFornecedor: 'M123' }] }, ana);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.itens[2].descricaoXml, 'MORTADELA FATIADA KG');
    assert.equal(r.json.itens[2].eanXml, '7890000000001');

    // Histórico do item
    r = await chamar(base, 'GET', `/api/conferencias/${id}/itens/1`, null, admin);
    assert.equal(r.json.eventos.length, 3);
    assert.equal(r.json.eventos[0].usuario, 'ANA CONFERENTE');

    // Finalizar: item 3 pendente (falta 10), item 2 falta 1, extra excesso 3 → pede confirmação
    r = await chamar(base, 'GET', `/api/conferencias/${id}`, null, ana);
    const versao = r.json.conferencia.versao;
    r = await chamar(base, 'POST', `/api/conferencias/${id}/finalizar`, { versao }, ana);
    assert.equal(r.status, 409);
    assert.equal(r.json.codigo, 'DIVERGENCIAS');
    assert.equal(r.json.resumo.faltante, 11);
    assert.equal(r.json.resumo.excedente, 3);
    // Só quem está com a trava finaliza
    r = await chamar(base, 'POST', `/api/conferencias/${id}/finalizar`, { confirmarDivergencias: true }, bia);
    assert.equal(r.status, 409);
    assert.equal(r.json.codigo, 'TRAVADA');
    // Versão desatualizada (chegou leitura nova depois da revisão)
    r = await chamar(base, 'POST', `/api/conferencias/${id}/finalizar`, { versao: versao - 1, confirmarDivergencias: true }, ana);
    assert.equal(r.json.codigo, 'VERSAO');
    r = await chamar(base, 'POST', `/api/conferencias/${id}/finalizar`, { versao, confirmarDivergencias: true, observacao: 'Faltou 1 sopão; mortadela não veio.' }, ana);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.conferencia.status, 'FINALIZADA');
    assert.equal(r.json.conferencia.finalizadaPor, 'ANA CONFERENTE');
    assert.equal(r.json.finalizacao.comDivergencia, true);
    assert.equal(r.json.finalizacao.numero, 1);

    // Finalizada: nova quantidade é recusada e guardada, sem somar
    const tardio = uuid();
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: tardio, sequencial: 3, quantidade: 10 }] }, ana);
    assert.equal(r.json.resultados[0].status, 'recusada');
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: tardio, sequencial: 3, quantidade: 10 }] }, ana);
    assert.equal(r.json.resultados[0].status, 'recusada');
    r = await chamar(base, 'GET', `/api/conferencias/${id}`, null, ana);
    assert.equal(r.json.itens[2].conferido, 0);

    // Nota já conferida não pode ser "iniciada" de novo
    r = await chamar(base, 'POST', '/api/conferencias', { nota: NOTA, itens: ITENS }, bia);
    assert.equal(r.status, 409);
    assert.equal(r.json.codigo, 'FINALIZADA');

    // A fotografia da finalização é imutável no banco
    assert.throws(() => app.db.prepare('UPDATE conferencia_finalizacoes SET observacao = ?').run('alterado'), /imutável/);
    assert.throws(() => app.db.prepare('DELETE FROM conferencia_eventos').run(), /imutável/);

    // Reabrir: sem motivo não; usuário comum que não finalizou não; quem finalizou sim
    r = await chamar(base, 'POST', `/api/conferencias/${id}/reabrir`, {}, ana);
    assert.equal(r.status, 400);
    r = await chamar(base, 'POST', `/api/conferencias/${id}/reabrir`, { motivo: 'Mortadela chegou depois' }, bia);
    assert.equal(r.status, 403);
    r = await chamar(base, 'POST', `/api/conferencias/${id}/reabrir`, { motivo: 'Mortadela chegou depois' }, admin);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.conferencia.status, 'ABERTA');
    assert.equal(r.json.conferencia.reaberturas, 1);
    assert.equal(r.json.conferencia.trava.usuario, 'BRITO');
    assert.equal(r.json.itens[2].conferido, 0); // mantém o que já estava conferido; o evento recusado não entra

    await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), sequencial: 3, quantidade: 10 }, { uuid: uuid(), sequencial: 2, quantidade: 1 }] }, admin);
    r = await chamar(base, 'GET', `/api/conferencias/${id}`, null, admin);
    r = await chamar(base, 'POST', `/api/conferencias/${id}/finalizar`, { versao: r.json.conferencia.versao, confirmarDivergencias: true }, admin);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.finalizacao.numero, 2);
    assert.equal(r.json.finalizacao.resumo.faltante, 0);
    assert.equal(r.json.finalizacao.resumo.excedente, 3); // só o item fora da nota

    // As duas finalizações continuam consultáveis (histórico / regerar PDF)
    r = await chamar(base, 'GET', `/api/conferencias/${id}/finalizacao?numero=1`, null, bia);
    assert.equal(r.json.resumo.faltante, 11);
    assert.equal(r.json.observacao, 'Faltou 1 sopão; mortadela não veio.');
    assert.deepEqual(r.json.participantes, ['ANA CONFERENTE']);
    r = await chamar(base, 'GET', `/api/conferencias/${id}/finalizacao`, null, bia);
    assert.equal(r.json.numero, 2);

    // Histórico pesquisável por número e fornecedor
    r = await chamar(base, 'GET', '/api/conferencias?busca=8048', null, bia);
    assert.equal(r.json.total, 1);
    r = await chamar(base, 'GET', '/api/conferencias?busca=atacad', null, bia);
    assert.equal(r.json.total, 1);
    r = await chamar(base, 'GET', '/api/conferencias?busca=nestle', null, bia);
    assert.equal(r.json.total, 0);
    r = await chamar(base, 'GET', '/api/conferencias?status=FINALIZADA', null, bia);
    assert.equal(r.json.total, 1);

    // Log de alterações
    r = await chamar(base, 'GET', `/api/conferencias/${id}/log`, null, admin);
    const acoes = r.json.log.map((l) => l.acao);
    for (const a of ['INICIO', 'ITEM_FORA_DA_NOTA', 'XML_IMPORTADO', 'FINALIZACAO', 'REABERTURA']) assert.ok(acoes.includes(a), a);

    // Sem sessão não entra
    r = await chamar(base, 'GET', '/api/conferencias', null, null);
    assert.equal(r.status, 401);
  } finally {
    await app.fechar();
  }
});

test('trava: assumir explicitamente, expiração e eventos de quem perdeu a trava', async () => {
  const amb = novoAmbiente({ TRAVA_CONFERENCIA_MINUTOS: '0.002' }); // ~120 ms
  const { app, base } = await subir(amb);
  try {
    const ana = await entrar(base, 21, 'ANA', 'cel-01');
    const bia = await entrar(base, 22, 'BIA', 'cel-02');
    const ana2 = await entrar(base, 21, 'ANA', 'cel-03');
    let r = await chamar(base, 'POST', '/api/conferencias', { nota: { ...NOTA, id: 5000 }, itens: ITENS }, ana);
    const id = r.json.conferencia.id;

    // Mesma pessoa em outro celular também é avisada
    r = await chamar(base, 'POST', '/api/conferencias', { nota: { ...NOTA, id: 5000 }, itens: ITENS }, ana2);
    assert.equal(r.json.codigo, 'TRAVADA');
    assert.match(r.json.erro, /outro celular/);

    // Bia assume explicitamente
    r = await chamar(base, 'POST', '/api/conferencias', { nota: { ...NOTA, id: 5000 }, itens: ITENS, assumir: true }, bia);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.conferencia.trava.usuario, 'BIA');

    // Ana estava sem rede: o que ela confirmou antes chega depois e NÃO se perde
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), sequencial: 2, quantidade: 5 }] }, ana);
    assert.equal(r.json.resultados[0].status, 'gravada');
    r = await chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: [{ uuid: uuid(), sequencial: 2, quantidade: 7 }] }, bia);
    assert.equal(r.json.resultados[0].conferido, 12);
    r = await chamar(base, 'GET', `/api/conferencias/${id}/log`, null, bia);
    assert.ok(r.json.log.some((l) => l.acao === 'TRANSFERENCIA'));
    assert.ok(r.json.log.some((l) => l.acao === 'EVENTOS_FORA_DA_TRAVA'));

    // Renovar trava de quem não é dono: recusado
    r = await chamar(base, 'POST', `/api/conferencias/${id}/trava`, {}, ana);
    assert.equal(r.json.codigo, 'TRAVADA');

    // Trava expira sozinha (celular desligado / esquecido)
    await new Promise((res) => setTimeout(res, 300));
    r = await chamar(base, 'POST', `/api/conferencias/${id}/trava`, {}, ana);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.trava.usuario, 'ANA');

    // Liberar
    r = await chamar(base, 'POST', `/api/conferencias/${id}/liberar`, {}, ana);
    r = await chamar(base, 'GET', `/api/conferencias/${id}`, null, bia);
    assert.equal(r.json.conferencia.trava, null);

    // Nota mudou no VF (produto cadastrado depois): itens atualizados sem perder o conferido
    const itens2 = ITENS.map((i) => (i.sequencial === 3 ? { ...i, produtoId: 9999, descricao: 'MORTADELA', cadastrado: true } : i));
    r = await chamar(base, 'POST', '/api/conferencias', { nota: { ...NOTA, id: 5000 }, itens: itens2 }, bia);
    assert.equal(r.json.itens[2].produtoId, 9999);
    assert.equal(r.json.itens[2].cadastrado, true);
    assert.equal(r.json.itens[1].conferido, 12);
  } finally {
    await app.fechar();
  }
});

test('concorrência: 10 celulares enviando ao mesmo tempo, com reenvios, somam certo', async () => {
  const amb = novoAmbiente();
  const { app, base } = await subir(amb);
  try {
    const tokens = [];
    for (let i = 0; i < 10; i++) tokens.push(await entrar(base, 100 + i, `CONF ${i}`, `cel-${i}`));
    let r = await chamar(base, 'POST', '/api/conferencias', { nota: { ...NOTA, id: 6000 }, itens: ITENS }, tokens[0]);
    const id = r.json.conferencia.id;
    const lotes = tokens.map(() => Array.from({ length: 20 }, () => ({ uuid: uuid(), sequencial: 1, quantidade: 1 })));
    // cada lote é enviado duas vezes, em paralelo (simula reenvio por timeout)
    await Promise.all(lotes.flatMap((l, i) => [
      chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: l }, tokens[i]),
      chamar(base, 'POST', `/api/conferencias/${id}/eventos`, { eventos: l }, tokens[i]),
    ]));
    r = await chamar(base, 'GET', `/api/conferencias/${id}`, null, tokens[0]);
    assert.equal(r.json.itens[0].conferido, 200);
    assert.equal(r.json.itens[0].registros, 200);
    assert.equal(r.json.participantes.length, 10);
  } finally {
    await app.fechar();
  }
});

test('migração: banco da versão 1.0 (só inventário) ganha as tabelas da conferência sem perder dados', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'conferencia-migra-'));
  const arq = path.join(dir, 'estoque.db');
  const db1 = abrirBanco(arq);
  db1.prepare("INSERT INTO inventarios (nome, loja_id, status, aberto_em, aberto_por_id, aberto_por_nome) VALUES ('X', 1, 'ABERTO', 'a', 4, 'B')").run();
  db1.exec('DELETE FROM versao_esquema; INSERT INTO versao_esquema VALUES (1)');
  db1.exec('DROP TABLE conferencia_log; DROP TABLE conferencia_finalizacoes; DROP TABLE conferencia_eventos_recusados; DROP TABLE conferencia_eventos; DROP TABLE conferencia_itens; DROP TABLE conferencias');
  db1.close();
  const db2 = abrirBanco(arq);
  assert.equal(db2.prepare('SELECT versao FROM versao_esquema').get().versao, 2);
  assert.equal(db2.prepare('SELECT COUNT(*) n FROM inventarios').get().n, 1);
  assert.equal(db2.prepare('SELECT COUNT(*) n FROM conferencias').get().n, 0);
  db2.close();
});
