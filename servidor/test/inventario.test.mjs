// Testes de integração do servidor real (HTTP), simulando vários celulares ao mesmo tempo.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { carregarConfig } from '../src/config.mjs';
import { criarAplicacao } from '../src/app.mjs';

function novoAmbiente(pasta) {
  const dir = pasta || fs.mkdtempSync(path.join(os.tmpdir(), 'estoque-teste-'));
  const config = carregarConfig({ PASTA_DADOS: dir, PORTA: '0', HOST: '127.0.0.1', MODO_TESTE: '1', ADMIN_VAREJO_USUARIO_IDS: '4,7', BACKUP_MINUTOS: '0' });
  return { dir, config };
}

async function subir(amb) {
  const app = criarAplicacao(amb.config, { info() {}, error() {} });
  const end = await app.ouvir();
  const base = `http://127.0.0.1:${end.port}`;
  return { app, base };
}

async function chamar(base, metodo, caminho, corpo, token) {
  const r = await fetch(base + caminho, {
    method: metodo,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: corpo ? JSON.stringify(corpo) : undefined,
  });
  const texto = await r.text();
  let json = null;
  try { json = JSON.parse(texto); } catch { /* arquivo */ }
  return { status: r.status, json, texto, headers: r.headers };
}

async function entrar(base, id, nome, dispositivo) {
  const r = await chamar(base, 'POST', '/api/sessao', { tokenVarejo: `TESTE:${id}:${nome}`, dispositivoId: dispositivo, dispositivoNome: `Celular ${dispositivo}` });
  assert.equal(r.status, 200, r.texto);
  return r.json.token;
}

let seq = 0;
const uuid = (p = 'u') => `${p}-${process.pid}-${Date.now()}-${++seq}-${Math.random().toString(36).slice(2, 8)}`;
const produto = (id, ean, extra = {}) => ({ produtoId: id, descricao: `PRODUTO ${id}`, codigoInterno: String(id), eanLido: ean, eanExportacao: ean, fator: 1, ...extra });

test('fluxo completo: abrir, participar, somar (10+5+20=35), idempotência, encerrar, gerar arquivo', async () => {
  const amb = novoAmbiente();
  const { app, base } = await subir(amb);
  try {
    const admin = await entrar(base, 4, 'BRITO', 'cel-admin');
    const rep1 = await entrar(base, 21, 'REPOSITOR 1', 'cel-01');
    const rep2 = await entrar(base, 22, 'REPOSITOR 2', 'cel-02');

    // Sem inventário aberto
    let r = await chamar(base, 'GET', '/api/inventarios/atual', null, rep1);
    assert.equal(r.json.inventario, null);

    // Usuário comum não cria inventário
    r = await chamar(base, 'POST', '/api/inventarios', { nome: 'Geral dezembro' }, rep1);
    assert.equal(r.status, 403);

    r = await chamar(base, 'POST', '/api/inventarios', { nome: 'Geral dezembro' }, admin);
    assert.equal(r.status, 200, r.texto);
    const inv = r.json.id;

    // Só um aberto por vez
    r = await chamar(base, 'POST', '/api/inventarios', { nome: 'Outro' }, admin);
    assert.equal(r.status, 409);

    r = await chamar(base, 'GET', '/api/inventarios/atual', null, rep1);
    assert.equal(r.json.inventario.nome, 'Geral dezembro');
    assert.equal(r.json.inventario.abertoPor, 'BRITO');

    await chamar(base, 'POST', `/api/inventarios/${inv}/participar`, {}, rep1);
    await chamar(base, 'POST', `/api/inventarios/${inv}/participar`, {}, rep2);

    // Exemplo do pedido: repositor 1 conta 10 e depois 5; repositor 2 conta 20.
    const u1 = uuid(); const u2 = uuid(); const u3 = uuid();
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: u1, ...produto(6477, '7896444190451'), quantidadeLida: 10 }] }, rep1);
    assert.equal(r.json.resultados[0].status, 'gravada');
    assert.equal(r.json.resultados[0].totalProduto, 10);
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: u2, ...produto(6477, '7896444190451'), quantidadeLida: 5 }] }, rep1);
    assert.equal(r.json.resultados[0].totalProduto, 15);
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: u3, ...produto(6477, '7896444190451'), quantidadeLida: 20 }] }, rep2);
    assert.equal(r.json.resultados[0].totalProduto, 35);

    // Reenvio (falha de conexão): mesmo uuid não soma de novo
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: u3, ...produto(6477, '7896444190451'), quantidadeLida: 20 }] }, rep2);
    assert.equal(r.json.resultados[0].status, 'duplicada');
    assert.equal(r.json.resultados[0].totalProduto, 35);

    // Caixa com 12 (fator): 2 caixas = 24 unidades, calculado no servidor
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), ...produto(500, '17891000000001', { eanExportacao: '7891000000001', fator: 12 }), quantidadeLida: 2, quantidade: 999 }] }, rep2);
    assert.equal(r.json.resultados[0].quantidade, 24);

    // Produto pesado (kg) com decimais
    await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), ...produto(1688, '2000016880000'), quantidadeLida: 1.25 }] }, rep1);
    await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), ...produto(1688, '2000016880000'), quantidadeLida: 0.322 }] }, rep2);

    // Produto sem EAN numérico: contado, mas não exportável
    await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), ...produto(77, null, { eanExportacao: null }), quantidadeLida: 4 }] }, rep1);

    // Contagem errada e desfeita (estorno) por quem contou
    const errado = uuid();
    await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: errado, ...produto(6477, '7896444190451'), quantidadeLida: 100 }] }, rep1);
    // outro usuário comum não pode desfazer
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), tipo: 'ESTORNO', estornaUuid: errado }] }, rep2);
    assert.equal(r.json.resultados[0].status, 'invalida');
    const est = uuid();
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: est, tipo: 'ESTORNO', estornaUuid: errado }] }, rep1);
    assert.equal(r.json.resultados[0].status, 'gravada');
    assert.equal(r.json.resultados[0].totalProduto, 35);
    // desfazer duas vezes não é aceito
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), tipo: 'ESTORNO', estornaUuid: errado }] }, rep1);
    assert.equal(r.json.resultados[0].status, 'invalida');

    // Validações
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), ...produto(1, '1'), quantidadeLida: 0 }, { uuid: 'x', ...produto(1, '1'), quantidadeLida: 1 }] }, rep1);
    assert.deepEqual(r.json.resultados.map((x) => x.status), ['invalida', 'invalida']);

    // Painel e histórico preservado
    r = await chamar(base, 'GET', `/api/inventarios/${inv}/painel`, null, admin);
    assert.equal(r.json.inventario.celulares, 2);
    assert.equal(r.json.inventario.participantes, 2);
    r = await chamar(base, 'GET', `/api/inventarios/${inv}/produtos/6477`, null, admin);
    assert.equal(r.json.quantidade, 35);
    assert.equal(r.json.historico.length, 5); // 10, 5, 20, 100 e o estorno -100
    assert.deepEqual(r.json.funcionarios.sort(), ['REPOSITOR 1', 'REPOSITOR 2']);
    r = await chamar(base, 'GET', `/api/inventarios/${inv}/produtos?busca=789644`, null, rep1);
    assert.equal(r.json.total, 1);

    // Arquivo só depois de encerrar
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/arquivo`, {}, admin);
    assert.equal(r.status, 409);

    // Encerramento com celular avisando pendências
    await chamar(base, 'POST', `/api/inventarios/${inv}/pendentes`, { pendentes: 3 }, rep2);
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/encerrar`, {}, rep1);
    assert.equal(r.status, 403);
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/encerrar`, {}, admin);
    assert.equal(r.status, 409);
    assert.equal(r.json.codigo, 'PENDENTES');
    assert.equal(r.json.celulares[0].pendentes, 3);
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/encerrar`, { forcar: true }, admin);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.inventario.status, 'ENCERRADO');

    // Depois do encerramento: guardado para auditoria, mas não somado
    const tarde = uuid();
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: tarde, ...produto(6477, '7896444190451'), quantidadeLida: 50 }] }, rep2);
    assert.equal(r.json.resultados[0].status, 'recusada');
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: tarde, ...produto(6477, '7896444190451'), quantidadeLida: 50 }] }, rep2);
    assert.equal(r.json.resultados[0].status, 'recusada');
    r = await chamar(base, 'GET', `/api/inventarios/${inv}/produtos/6477`, null, admin);
    assert.equal(r.json.quantidade, 35);
    assert.equal(app.db.prepare('SELECT COUNT(*) n FROM contagens_recusadas').get().n, 1);

    // Geração do arquivo (Cypher Tipo 01, padrão)
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/arquivo`, {}, rep1);
    assert.equal(r.status, 403);
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/arquivo`, {}, admin);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.formato, 'CYPHER_T1');
    assert.equal(r.json.tipoImportacao, 'SUBSTITUIR');
    assert.equal(r.json.produtosExportados, 3);
    assert.equal(r.json.naoExportados.length, 1);
    assert.equal(r.json.naoExportados[0].produtoId, 77);
    assert.match(r.json.nomeArquivo, /^InvCypherT1_INV\d+_Geral-dezembro_\d{8}-\d{6}\.txt$/);

    const arq = await chamar(base, 'GET', `/api/arquivos/${r.json.exportacaoId}/download`, null, admin);
    assert.equal(arq.status, 200);
    assert.equal(arq.texto, '00000000000500;24.0000\r\n02000016880000;1.5720\r\n07896444190451;35.0000\r\n'.replace('00000000000500', '07891000000001'));
    assert.equal(arq.headers.get('x-sha256'), r.json.sha256);

    // Link temporário para baixar no computador (sem login)
    const viaLink = await chamar(base, 'GET', r.json.linkTemporario);
    assert.equal(viaLink.texto, arq.texto);
    assert.equal((await chamar(base, 'GET', '/d/invalido')).status, 404);

    // Compex
    r = await chamar(base, 'POST', `/api/inventarios/${inv}/arquivo`, { formato: 'COMPEX_PT20' }, admin);
    const compex = await chamar(base, 'GET', r.json.linkTemporario);
    assert.equal(compex.texto, 'C|07891000000001|24.000\r\nC|02000016880000|1.572\r\nC|07896444190451|35.000\r\n');

    // Backups gerados (abertura, encerramento, arquivo)
    const backups = fs.readdirSync(amb.config.pastaBackups);
    assert.ok(backups.some((b) => b.includes('encerramento')));
    assert.ok(backups.some((b) => b.includes('arquivo')));

    // Auditoria registra as operações
    const acoes = app.db.prepare('SELECT acao FROM auditoria').all().map((a) => a.acao);
    for (const a of ['INVENTARIO_ABERTO', 'INVENTARIO_ENCERRADO', 'ARQUIVO_GERADO']) assert.ok(acoes.includes(a), a);
  } finally {
    await app.fechar();
  }
});

test('contagem simultânea: 20 celulares, mesmos produtos, reenvios duplicados -> soma exata', async () => {
  const amb = novoAmbiente();
  const { app, base } = await subir(amb);
  try {
    const admin = await entrar(base, 4, 'BRITO', 'adm');
    const inv = (await chamar(base, 'POST', '/api/inventarios', { nome: 'Carga simultânea' }, admin)).json.id;
    const celulares = await Promise.all(Array.from({ length: 20 }, (_, i) => entrar(base, 100 + i, `FUNC ${i}`, `cel-${i}`)));
    const esperado = new Map();
    const lotes = celulares.map((token, i) => {
      const itens = [];
      for (let k = 0; k < 150; k++) {
        const prod = 1 + ((i * 7 + k) % 25); // 25 produtos, todos contados por vários celulares
        const q = (k % 4) + 1 + (prod === 3 ? 0.125 : 0);
        itens.push({ uuid: uuid(`c${i}`), ...produto(prod, String(7890000000000 + prod)), quantidadeLida: q });
        esperado.set(prod, (esperado.get(prod) || 0) + q);
      }
      return { token, itens };
    });
    // Cada celular envia em lotes de 10, em paralelo, e ainda REENVIA tudo (simulando queda de conexão).
    await Promise.all(lotes.map(async ({ token, itens }) => {
      for (let i = 0; i < itens.length; i += 10) {
        const lote = itens.slice(i, i + 10);
        await Promise.all([
          chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: lote }, token),
          chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: lote }, token),
        ]);
      }
    }));
    const total = app.db.prepare('SELECT COUNT(*) n FROM contagens').get().n;
    assert.equal(total, 20 * 150);
    for (const [prod, q] of esperado) {
      const t = app.db.prepare('SELECT quantidade FROM totais WHERE inventario_id = ? AND produto_id = ?').get(inv, prod).quantidade;
      assert.ok(Math.abs(t - q) < 1e-6, `produto ${prod}: ${t} != ${q}`);
    }
    const r = await chamar(base, 'GET', `/api/inventarios/${inv}/painel`, null, admin);
    assert.equal(r.json.inventario.celulares, 20);
    assert.equal(r.json.inventario.produtosContados, 25);
  } finally {
    await app.fechar();
  }
});

test('conexão cortada no meio do envio: o reenvio não duplica', async () => {
  const amb = novoAmbiente();
  const { app, base } = await subir(amb);
  try {
    const admin = await entrar(base, 4, 'BRITO', 'adm');
    const inv = (await chamar(base, 'POST', '/api/inventarios', { nome: 'Queda de conexão' }, admin)).json.id;
    const item = { uuid: uuid('queda'), ...produto(10, '7891'), quantidadeLida: 7 };
    // Envia e aborta sem esperar a resposta (como um celular que perdeu o Wi-Fi).
    const ctl = new AbortController();
    const envio = fetch(`${base}/api/inventarios/${inv}/contagens`, { method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${admin}` }, body: JSON.stringify({ itens: [item] }), signal: ctl.signal }).catch(() => null);
    setTimeout(() => ctl.abort(), 1);
    await envio;
    await new Promise((r) => setTimeout(r, 100));
    for (let i = 0; i < 3; i++) await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [item] }, admin);
    const t = app.db.prepare('SELECT quantidade, registros FROM totais WHERE inventario_id = ? AND produto_id = 10').get(inv);
    assert.equal(t.quantidade, 7);
    assert.equal(t.registros, 1);
  } finally {
    await app.fechar();
  }
});

test('dados persistem após desligar/religar o servidor; diário e backup permitem recuperar', async () => {
  const amb = novoAmbiente();
  let { app, base } = await subir(amb);
  const admin = await entrar(base, 4, 'BRITO', 'adm');
  const inv = (await chamar(base, 'POST', '/api/inventarios', { nome: 'Persistência' }, admin)).json.id;
  await chamar(base, 'POST', `/api/inventarios/${inv}/contagens`, { itens: [{ uuid: uuid(), ...produto(1, '781'), quantidadeLida: 3 }, { uuid: uuid(), ...produto(1, '781'), quantidadeLida: 4 }, { uuid: uuid(), ...produto(2, '782'), quantidadeLida: 1.5 }] }, admin);
  await app.fechar();

  ({ app, base } = await subir(amb));
  try {
    // Sessão continua válida após reinício (gravada no banco)
    const r = await chamar(base, 'GET', `/api/inventarios/${inv}/produtos/1`, null, admin);
    assert.equal(r.status, 200, r.texto);
    assert.equal(r.json.quantidade, 7);
    const diario = fs.readdirSync(amb.config.pastaDiario);
    assert.equal(diario.length, 1);
    const linhas = fs.readFileSync(path.join(amb.config.pastaDiario, diario[0]), 'utf8').trim().split('\n');
    assert.equal(linhas.length, 3);
  } finally {
    await app.fechar();
  }
  // Reconstrução de emergência a partir do diário
  const saida = execFileSync(process.execPath, ['--disable-warning=ExperimentalWarning', 'src/reconstruir-do-diario.mjs', String(inv)], {
    cwd: path.resolve(import.meta.dirname, '..'), env: { ...process.env, PASTA_DADOS: amb.dir }, encoding: 'utf8',
  });
  assert.match(saida, /3 registros lidos, 2 produtos/);
  const csv = fs.readFileSync(path.join(amb.dir, `totais-do-diario-inv${inv}.csv`), 'utf8');
  assert.match(csv, /1;7/);
  assert.match(csv, /2;1,5/);
});

test('sessão: sem token ou token falso é recusado; admin vem da lista do servidor', async () => {
  const amb = novoAmbiente();
  const { app, base } = await subir(amb);
  try {
    assert.equal((await chamar(base, 'GET', '/api/inventarios/atual')).status, 401);
    assert.equal((await chamar(base, 'GET', '/api/inventarios/atual', null, 'falso')).status, 401);
    assert.equal((await chamar(base, 'POST', '/api/sessao', { tokenVarejo: 'qualquer', dispositivoId: 'x' })).status, 401);
    const t7 = await entrar(base, 7, 'SEGUNDO ADMIN', 'a2');
    assert.equal((await chamar(base, 'GET', '/api/eu', null, t7)).json.admin, true);
    const t8 = await entrar(base, 8, 'COMUM', 'c');
    assert.equal((await chamar(base, 'GET', '/api/eu', null, t8)).json.admin, false);
    // cancelar exige motivo
    const inv = (await chamar(base, 'POST', '/api/inventarios', { nome: 'Cancelar' }, t7)).json.id;
    assert.equal((await chamar(base, 'POST', `/api/inventarios/${inv}/cancelar`, { motivo: '' }, t7)).status, 400);
    const c = await chamar(base, 'POST', `/api/inventarios/${inv}/cancelar`, { motivo: 'Aberto por engano' }, t7);
    assert.equal(c.json.status, 'CANCELADO');
    assert.equal((await chamar(base, 'GET', '/api/inventarios/atual', null, t8)).json.inventario, null);
  } finally {
    await app.fechar();
  }
});
