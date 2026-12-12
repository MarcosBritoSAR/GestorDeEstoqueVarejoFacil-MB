// API HTTP do servidor central (JSON). Todos os celulares falam com este servidor.
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import { abrirBanco } from './db.mjs';
import { ServicoInventario, ErroRegra } from './inventario.mjs';
import { conferirIdentidade, ErroIdentidade } from './varejo.mjs';
import { FORMATOS, FORMATO_PADRAO } from './coletor.mjs';
import { fazerBackup, agendarBackups } from './backup.mjs';
import { ServicoConferencia } from './conferencia.mjs';

export const VERSAO = '1.1.0';

function enderecosLocais(porta) {
  const lista = [];
  for (const ifs of Object.values(os.networkInterfaces())) {
    for (const i of ifs || []) if (i.family === 'IPv4' && !i.internal) lista.push(`http://${i.address}:${porta}`);
  }
  return lista;
}

function lerCorpo(req, limite = 2 * 1024 * 1024) {
  return new Promise((resolve, reject) => {
    let tamanho = 0;
    const partes = [];
    req.on('data', (c) => {
      tamanho += c.length;
      if (tamanho > limite) { reject(new ErroRegra('Requisição grande demais.', 413)); req.destroy(); return; }
      partes.push(c);
    });
    req.on('end', () => {
      if (!partes.length) return resolve({});
      try { resolve(JSON.parse(Buffer.concat(partes).toString('utf8'))); } catch { reject(new ErroRegra('JSON inválido.')); }
    });
    req.on('error', reject);
  });
}

function enviar(res, status, corpo) {
  const texto = JSON.stringify(corpo);
  res.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store', 'content-length': Buffer.byteLength(texto) });
  res.end(texto);
}

function enviarArquivo(res, exportacao) {
  if (!fs.existsSync(exportacao.arquivo)) throw new ErroRegra('Arquivo não está mais no servidor.', 410);
  const conteudo = fs.readFileSync(exportacao.arquivo);
  res.writeHead(200, {
    'content-type': 'text/plain; charset=us-ascii',
    'content-disposition': `attachment; filename="${exportacao.nome_download}"`,
    'content-length': conteudo.length,
    'x-sha256': exportacao.sha256,
    'cache-control': 'no-store',
  });
  res.end(conteudo);
}

export function criarAplicacao(config, log = console) {
  const db = abrirBanco(config.arquivoBanco);
  const servico = new ServicoInventario(db, config);
  const conferencias = new ServicoConferencia(db, config);

  const rotas = [];
  const rota = (metodo, padrao, publica, fn) => {
    const nomes = [];
    const re = new RegExp('^' + padrao.replace(/:(\w+)/g, (_, n) => { nomes.push(n); return '([^/]+)'; }) + '$');
    rotas.push({ metodo, re, nomes, publica, fn });
  };

  // ---------------------------------------------------------------- públicas
  rota('GET', '/api/saude', true, () => ({ ok: true, versao: VERSAO, horario: new Date().toISOString(), lojaId: config.lojaId }));

  rota('POST', '/api/sessao', true, async ({ corpo }) => {
    const identidade = await conferirIdentidade(config, corpo.tokenVarejo);
    return servico.criarSessao(identidade, corpo.dispositivoId, corpo.dispositivoNome);
  });

  rota('GET', '/api/formatos', true, () => ({
    padrao: FORMATO_PADRAO,
    formatos: Object.entries(FORMATOS).map(([id, f]) => ({ id, descricao: f.descricao, codigoVarejo: f.codigoVarejo })),
  }));

  // ---------------------------------------------------------------- autenticadas
  rota('GET', '/api/eu', false, ({ sessao }) => ({ id: sessao.usuario_id, nome: sessao.usuario_nome, admin: !!sessao.admin, dispositivoId: sessao.dispositivo_id, expiraEm: sessao.expira_em }));
  rota('GET', '/api/inventarios/atual', false, ({ sessao }) => servico.inventarioAtual(sessao));
  rota('GET', '/api/inventarios', false, ({ sessao }) => { servico.exigirAdmin(sessao); return { inventarios: servico.listarInventarios() }; });
  rota('POST', '/api/inventarios', false, ({ sessao, corpo }) => {
    const r = servico.criarInventario(sessao, corpo);
    try { fazerBackup(db, config, 'abertura'); } catch (e) { log.error?.(e.message); }
    return r;
  });
  rota('GET', '/api/inventarios/:id', false, ({ p }) => servico.resumoCurto(servico.buscarInventario(p.id)));
  rota('POST', '/api/inventarios/:id/participar', false, ({ sessao, p }) => servico.participar(sessao, p.id));
  rota('POST', '/api/inventarios/:id/contagens', false, ({ sessao, p, corpo }) => servico.registrarContagens(sessao, p.id, corpo.itens, corpo.pendentes));
  rota('POST', '/api/inventarios/:id/pendentes', false, ({ sessao, p, corpo }) => { servico.informarPendentes(sessao, p.id, corpo.pendentes); return { ok: true }; });
  rota('GET', '/api/inventarios/:id/painel', false, ({ p }) => servico.painel(p.id));
  rota('GET', '/api/inventarios/:id/produtos', false, ({ p, q }) => servico.produtos(p.id, { busca: q.get('busca'), start: q.get('start'), count: q.get('count') }));
  rota('GET', '/api/inventarios/:id/produtos/:produtoId', false, ({ p }) => servico.produtoDetalhe(p.id, p.produtoId));
  rota('POST', '/api/inventarios/:id/encerrar', false, ({ sessao, p, corpo }) => {
    const r = servico.encerrar(sessao, p.id, { forcar: corpo.forcar === true });
    try { fazerBackup(db, config, 'encerramento'); } catch (e) { log.error?.(e.message); }
    return r;
  });
  rota('POST', '/api/inventarios/:id/cancelar', false, ({ sessao, p, corpo }) => {
    const r = servico.cancelar(sessao, p.id, corpo);
    try { fazerBackup(db, config, 'cancelamento'); } catch (e) { log.error?.(e.message); }
    return r;
  });
  rota('POST', '/api/inventarios/:id/arquivo', false, ({ sessao, p, corpo }) => {
    const r = servico.gerarExportacao(sessao, p.id, { formato: corpo.formato || FORMATO_PADRAO });
    try { fazerBackup(db, config, 'arquivo'); } catch (e) { log.error?.(e.message); }
    return r;
  });
  rota('GET', '/api/inventarios/:id/arquivos', false, ({ sessao, p }) => { servico.exigirAdmin(sessao); return { arquivos: servico.listarExportacoes(p.id) }; });
  rota('POST', '/api/arquivos/:id/link', false, ({ sessao, p }) => servico.novoLink(sessao, p.id));
  rota('GET', '/api/arquivos/:id/download', false, ({ sessao, p, res }) => { servico.exigirAdmin(sessao); enviarArquivo(res, servico.exportacaoPorId(p.id)); return undefined; });

  // ---------------------------------------------------------------- recebimento (conferência de notas)
  // Nenhuma destas rotas fala com o Varejo Fácil: a conferência não movimenta estoque.
  rota('GET', '/api/conferencias', false, ({ q }) => conferencias.listar({ busca: q.get('busca'), status: q.get('status'), start: q.get('start'), count: q.get('count') }));
  rota('GET', '/api/conferencias/situacao', false, ({ q }) => conferencias.situacaoNotas(q.get('notas')));
  rota('POST', '/api/conferencias', false, ({ sessao, corpo }) => conferencias.iniciar(sessao, corpo));
  rota('GET', '/api/conferencias/:id', false, ({ sessao, p }) => conferencias.detalhe(p.id, sessao));
  rota('POST', '/api/conferencias/:id/trava', false, ({ sessao, p, corpo }) => conferencias.renovarTrava(sessao, p.id, corpo));
  rota('POST', '/api/conferencias/:id/liberar', false, ({ sessao, p }) => conferencias.liberar(sessao, p.id));
  rota('POST', '/api/conferencias/:id/eventos', false, ({ sessao, p, corpo }) => conferencias.registrarEventos(sessao, p.id, corpo.eventos));
  rota('POST', '/api/conferencias/:id/xml', false, ({ sessao, p, corpo }) => conferencias.informarXml(sessao, p.id, corpo));
  rota('GET', '/api/conferencias/:id/itens/:seq', false, ({ p }) => conferencias.historicoItem(p.id, p.seq));
  rota('POST', '/api/conferencias/:id/finalizar', false, ({ sessao, p, corpo }) => {
    const r = conferencias.finalizar(sessao, p.id, corpo);
    try { fazerBackup(db, config, 'conferencia'); } catch (e) { log.error?.(e.message); }
    return r;
  });
  rota('GET', '/api/conferencias/:id/finalizacao', false, ({ p, q }) => conferencias.finalizacao(p.id, q.get('numero')));
  rota('POST', '/api/conferencias/:id/reabrir', false, ({ sessao, p, corpo }) => conferencias.reabrir(sessao, p.id, corpo));
  rota('GET', '/api/conferencias/:id/log', false, ({ p }) => conferencias.logDe(p.id));

  async function tratar(req, res) {
    const url = new URL(req.url, 'http://local');
    try {
      if (req.method === 'GET' && url.pathname.startsWith('/d/')) {
        enviarArquivo(res, servico.exportacaoPorLink(url.pathname.slice(3)));
        return;
      }
      if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/index.html')) {
        const ends = enderecosLocais(config.porta).map((e) => `<li><code>${e}</code></li>`).join('');
        const atual = servico.inventarioAtual(null).inventario;
        const abertas = db.prepare("SELECT COUNT(*) n FROM conferencias WHERE status = 'ABERTA'").get().n;
        const finalizadas = db.prepare("SELECT COUNT(*) n FROM conferencias WHERE status = 'FINALIZADA'").get().n;
        res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
        res.end(`<!doctype html><meta charset="utf-8"><title>Gestão de Estoque - Servidor</title>
<style>body{font-family:Segoe UI,Arial;margin:40px;max-width:760px}code{background:#eee;padding:2px 6px;border-radius:4px}</style>
<h1>Gestão de Estoque – Varejo Fácil</h1><p>Servidor central (inventário e recebimento) <b>funcionando</b> (versão ${VERSAO}).</p>
<p>Configure nos celulares (Configurações &gt; Servidor do inventário) um destes endereços:</p><ul>${ends || '<li>nenhuma rede encontrada</li>'}</ul>
<p>Inventário aberto: <b>${atual ? `${atual.nome} (#${atual.id}) – ${atual.produtosContados} produtos, ${atual.unidadesContadas} unidades` : 'nenhum'}</b></p>
<p>Recebimento: <b>${abertas}</b> conferência(s) de nota em andamento, <b>${finalizadas}</b> finalizada(s).</p>`);
        return;
      }
      const r = rotas.find((x) => x.metodo === req.method && x.re.test(url.pathname));
      if (!r) throw new ErroRegra('Rota não encontrada.', 404);
      const m = url.pathname.match(r.re);
      const p = Object.fromEntries(r.nomes.map((n, i) => [n, decodeURIComponent(m[i + 1])]));
      let sessao = null;
      if (!r.publica) {
        const auth = req.headers.authorization || '';
        sessao = servico.obterSessao(auth.startsWith('Bearer ') ? auth.slice(7) : null);
        if (!sessao) throw new ErroRegra('Sessão do servidor expirada. Entre novamente.', 401, { codigo: 'SESSAO' });
      }
      const corpo = req.method === 'POST' ? await lerCorpo(req) : {};
      const resultado = await r.fn({ req, res, sessao, p, q: url.searchParams, corpo });
      if (resultado !== undefined) enviar(res, 200, resultado);
    } catch (e) {
      if (e instanceof ErroRegra || e instanceof ErroIdentidade) {
        enviar(res, e.status, { erro: e.message, ...(e.extra || {}) });
      } else {
        log.error?.(`Erro inesperado em ${req.method} ${url.pathname}: ${e.stack || e}`);
        enviar(res, 500, { erro: 'Erro interno do servidor. Os dados já gravados estão preservados.' });
      }
    }
  }

  const servidor = http.createServer((req, res) => { tratar(req, res); });
  servidor.keepAliveTimeout = 30_000;
  const timerBackup = agendarBackups(db, config, log);

  return {
    db,
    servico,
    conferencias,
    servidor,
    enderecos: () => enderecosLocais(config.porta),
    ouvir: () => new Promise((resolve) => servidor.listen(config.porta, config.host, () => resolve(servidor.address()))),
    fechar: () => new Promise((resolve) => {
      if (timerBackup) clearInterval(timerBackup);
      servidor.close(() => { try { db.close(); } catch { /* */ } resolve(); });
      servidor.closeAllConnections?.();
    }),
  };
}
