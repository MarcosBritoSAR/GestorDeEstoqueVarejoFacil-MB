// Regras do inventário compartilhado. O servidor é a fonte oficial dos dados:
// recebe as contagens de todos os celulares, guarda cada uma (histórico) e soma no total
// do produto na MESMA transação, de forma atômica e sem duplicidade.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { transacao } from './db.mjs';
import { FORMATOS, FORMATO_PADRAO, gerarArquivo, lerArquivo } from './coletor.mjs';

export class ErroRegra extends Error {
  constructor(mensagem, status = 400, extra = {}) {
    super(mensagem);
    this.status = status;
    this.extra = extra;
  }
}

const agora = () => new Date().toISOString();
const hash = (t) => crypto.createHash('sha256').update(t).digest('hex');
const UUID_OK = /^[A-Za-z0-9_-]{8,64}$/;
const MAX_QUANTIDADE = 1_000_000;

function arred4(v) {
  return Math.round((v + Number.EPSILON) * 10000) / 10000;
}

export class ServicoInventario {
  constructor(db, config) {
    this.db = db;
    this.config = config;
    fs.mkdirSync(config.pastaDiario, { recursive: true });
    fs.mkdirSync(config.pastaExportacoes, { recursive: true });
  }

  // ------------------------------------------------------------------ auditoria / diário

  auditar(sessao, acao, inventarioId, detalhes) {
    this.db.prepare(
      'INSERT INTO auditoria (quando, usuario_id, usuario_nome, dispositivo_id, acao, inventario_id, detalhes) VALUES (?,?,?,?,?,?,?)',
    ).run(agora(), sessao?.usuario_id ?? null, sessao?.usuario_nome ?? null, sessao?.dispositivo_id ?? null, acao,
      inventarioId ?? null, detalhes ? JSON.stringify(detalhes) : null);
  }

  /** Diário em texto (uma linha JSON por contagem), gravado com fsync: 2ª cópia independente do banco. */
  escreverDiario(registros) {
    if (!registros.length) return;
    const dia = agora().slice(0, 10);
    const arquivo = path.join(this.config.pastaDiario, `contagens-${dia}.jsonl`);
    const fd = fs.openSync(arquivo, 'a');
    try {
      fs.writeSync(fd, registros.map((r) => JSON.stringify(r)).join('\n') + '\n');
      fs.fsyncSync(fd);
    } finally {
      fs.closeSync(fd);
    }
  }

  // ------------------------------------------------------------------ sessões

  criarSessao(identidade, dispositivoId, dispositivoNome) {
    if (!dispositivoId || String(dispositivoId).length > 100) throw new ErroRegra('Identificação do aparelho inválida.');
    const token = crypto.randomBytes(32).toString('base64url');
    const admin = this.config.adminIds.includes(identidade.id) ? 1 : 0;
    const criada = new Date();
    const expira = new Date(criada.getTime() + this.config.sessaoHoras * 3600_000);
    this.db.prepare('DELETE FROM sessoes WHERE expira_em < ?').run(criada.toISOString());
    this.db.prepare(
      'INSERT INTO sessoes (token_hash, usuario_id, usuario_nome, usuario_login, admin, dispositivo_id, dispositivo_nome, criada_em, expira_em) VALUES (?,?,?,?,?,?,?,?,?)',
    ).run(hash(token), identidade.id, identidade.nome, identidade.login, admin, String(dispositivoId),
      dispositivoNome ? String(dispositivoNome).slice(0, 80) : null, criada.toISOString(), expira.toISOString());
    this.auditar({ usuario_id: identidade.id, usuario_nome: identidade.nome, dispositivo_id: String(dispositivoId) }, 'LOGIN', null, { admin: !!admin });
    return { token, expiraEm: expira.toISOString(), usuario: { id: identidade.id, nome: identidade.nome, admin: !!admin } };
  }

  obterSessao(token) {
    if (!token) return null;
    const s = this.db.prepare('SELECT * FROM sessoes WHERE token_hash = ?').get(hash(token));
    if (!s || s.expira_em < agora()) return null;
    return s;
  }

  exigirAdmin(sessao) {
    if (!sessao.admin) throw new ErroRegra('Somente administradores do inventário podem fazer esta operação.', 403);
  }

  // ------------------------------------------------------------------ inventários

  buscarInventario(id) {
    const inv = this.db.prepare('SELECT * FROM inventarios WHERE id = ?').get(Number(id));
    if (!inv) throw new ErroRegra('Inventário não encontrado.', 404);
    return inv;
  }

  resumoCurto(inv) {
    const n = this.db.prepare(`SELECT
        (SELECT COUNT(*) FROM totais WHERE inventario_id = ? AND quantidade <> 0) AS produtos,
        (SELECT COALESCE(SUM(quantidade),0) FROM totais WHERE inventario_id = ?) AS unidades,
        (SELECT COUNT(DISTINCT usuario_id) FROM participantes WHERE inventario_id = ?) AS funcionarios,
        (SELECT COUNT(DISTINCT dispositivo_id) FROM participantes WHERE inventario_id = ?) AS celulares,
        (SELECT COUNT(*) FROM contagens WHERE inventario_id = ?) AS registros,
        (SELECT MAX(recebido_em) FROM contagens WHERE inventario_id = ?) AS ultima_sincronizacao`)
      .get(inv.id, inv.id, inv.id, inv.id, inv.id, inv.id);
    return {
      id: inv.id,
      nome: inv.nome,
      observacao: inv.observacao,
      status: inv.status,
      abertoEm: inv.aberto_em,
      abertoPor: inv.aberto_por_nome,
      encerradoEm: inv.encerrado_em,
      encerradoPor: inv.encerrado_por_nome,
      canceladoEm: inv.cancelado_em,
      canceladoPor: inv.cancelado_por_nome,
      motivoCancelamento: inv.motivo_cancelamento,
      produtosContados: n.produtos,
      unidadesContadas: arred4(n.unidades),
      participantes: n.funcionarios,
      celulares: n.celulares,
      registros: n.registros,
      ultimaSincronizacao: n.ultima_sincronizacao,
    };
  }

  inventarioAtual(sessao) {
    const inv = this.db.prepare("SELECT * FROM inventarios WHERE status = 'ABERTO'").get();
    let participando = false;
    if (inv && sessao) {
      participando = !!this.db.prepare('SELECT 1 FROM participantes WHERE inventario_id = ? AND usuario_id = ? AND dispositivo_id = ?')
        .get(inv.id, sessao.usuario_id, sessao.dispositivo_id);
    }
    return { inventario: inv ? this.resumoCurto(inv) : null, participando, admin: !!sessao?.admin };
  }

  listarInventarios() {
    return this.db.prepare('SELECT * FROM inventarios ORDER BY id DESC LIMIT 100').all().map((i) => this.resumoCurto(i));
  }

  criarInventario(sessao, { nome, observacao }) {
    this.exigirAdmin(sessao);
    const nomeLimpo = String(nome || '').trim();
    if (nomeLimpo.length < 3) throw new ErroRegra('Informe um nome para o inventário (mínimo 3 letras).');
    return transacao(this.db, () => {
      if (this.db.prepare("SELECT 1 FROM inventarios WHERE status = 'ABERTO'").get()) {
        throw new ErroRegra('Já existe um inventário aberto. Encerre ou cancele antes de abrir outro.', 409);
      }
      const r = this.db.prepare(
        "INSERT INTO inventarios (nome, observacao, loja_id, status, aberto_em, aberto_por_id, aberto_por_nome) VALUES (?,?,?,'ABERTO',?,?,?)",
      ).run(nomeLimpo.slice(0, 120), observacao ? String(observacao).slice(0, 500) : null, this.config.lojaId, agora(), sessao.usuario_id, sessao.usuario_nome);
      const id = Number(r.lastInsertRowid);
      this.auditar(sessao, 'INVENTARIO_ABERTO', id, { nome: nomeLimpo });
      return this.resumoCurto(this.buscarInventario(id));
    });
  }

  participar(sessao, inventarioId) {
    const inv = this.buscarInventario(inventarioId);
    if (inv.status !== 'ABERTO') throw new ErroRegra('Este inventário não está aberto.', 409);
    const t = agora();
    this.db.prepare(`INSERT INTO participantes (inventario_id, usuario_id, usuario_nome, dispositivo_id, dispositivo_nome, entrou_em, ultimo_contato_em)
      VALUES (?,?,?,?,?,?,?)
      ON CONFLICT (inventario_id, usuario_id, dispositivo_id) DO UPDATE SET ultimo_contato_em = excluded.ultimo_contato_em, dispositivo_nome = excluded.dispositivo_nome`)
      .run(inv.id, sessao.usuario_id, sessao.usuario_nome, sessao.dispositivo_id, sessao.dispositivo_nome, t, t);
    this.auditar(sessao, 'PARTICIPAR', inv.id, null);
    return this.resumoCurto(inv);
  }

  /** O celular informa quantos registros ainda tem na fila (usado no encerramento). */
  informarPendentes(sessao, inventarioId, pendentes) {
    const n = Math.max(0, Math.floor(Number(pendentes) || 0));
    this.db.prepare('UPDATE participantes SET pendentes_informados = ?, ultimo_contato_em = ? WHERE inventario_id = ? AND usuario_id = ? AND dispositivo_id = ?')
      .run(n, agora(), Number(inventarioId), sessao.usuario_id, sessao.dispositivo_id);
  }

  // ------------------------------------------------------------------ contagens

  validarItem(item) {
    if (!item || typeof item !== 'object') return 'registro inválido';
    if (!UUID_OK.test(String(item.uuid || ''))) return 'identificador único (uuid) inválido';
    const tipo = item.tipo || 'CONTAGEM';
    if (tipo !== 'CONTAGEM' && tipo !== 'ESTORNO') return 'tipo inválido';
    if (tipo === 'ESTORNO') {
      if (!UUID_OK.test(String(item.estornaUuid || ''))) return 'estorno sem a contagem de origem';
      return null;
    }
    if (!Number.isInteger(Number(item.produtoId)) || Number(item.produtoId) <= 0) return 'produto inválido';
    const q = Number(item.quantidadeLida);
    if (!Number.isFinite(q) || q <= 0) return 'quantidade deve ser maior que zero';
    const fator = item.fator === undefined || item.fator === null ? 1 : Number(item.fator);
    if (!Number.isFinite(fator) || fator <= 0) return 'fator da embalagem inválido';
    if (q * fator > MAX_QUANTIDADE) return 'quantidade acima do limite';
    return null;
  }

  salvarProduto(item, t) {
    if (!item.produtoId) return;
    const codigos = Array.isArray(item.codigos) ? JSON.stringify(item.codigos.slice(0, 30)) : null;
    this.db.prepare(`INSERT INTO produtos (produto_id, descricao, codigo_interno, unidade, ean_exportacao, codigos_json, atualizado_em)
      VALUES (?,?,?,?,?,?,?)
      ON CONFLICT (produto_id) DO UPDATE SET
        descricao = COALESCE(excluded.descricao, produtos.descricao),
        codigo_interno = COALESCE(excluded.codigo_interno, produtos.codigo_interno),
        unidade = COALESCE(excluded.unidade, produtos.unidade),
        ean_exportacao = COALESCE(excluded.ean_exportacao, produtos.ean_exportacao),
        codigos_json = COALESCE(excluded.codigos_json, produtos.codigos_json),
        atualizado_em = excluded.atualizado_em`)
      .run(Number(item.produtoId), item.descricao ? String(item.descricao).slice(0, 200) : null,
        item.codigoInterno ? String(item.codigoInterno).slice(0, 40) : null,
        item.unidade ? String(item.unidade).slice(0, 10) : null,
        item.eanExportacao && /^\d{1,14}$/.test(String(item.eanExportacao)) ? String(item.eanExportacao) : null,
        codigos, t);
  }

  /**
   * Recebe um lote de registros de um celular. Cada registro é processado na sua própria
   * transação: grava a contagem (histórico) e soma no total do produto, ou nada.
   * Um uuid já recebido nunca é somado de novo (resposta "duplicada").
   */
  registrarContagens(sessao, inventarioId, itens, pendentes) {
    if (!Array.isArray(itens)) throw new ErroRegra('Lista de contagens inválida.');
    if (itens.length > 500) throw new ErroRegra('Envie no máximo 500 registros por vez.');
    const inv = this.buscarInventario(inventarioId);
    const resultados = [];
    const diario = [];
    for (const item of itens) {
      const uuid = String(item?.uuid || '');
      const erro = this.validarItem(item);
      if (erro) {
        resultados.push({ uuid, status: 'invalida', motivo: erro });
        continue;
      }
      try {
        const r = transacao(this.db, () => this.registrarUma(sessao, inv.id, item));
        resultados.push(r.resultado);
        if (r.diario) diario.push(r.diario);
      } catch (e) {
        if (e instanceof ErroRegra) resultados.push({ uuid, status: 'invalida', motivo: e.message });
        else throw e;
      }
    }
    this.escreverDiario(diario);
    if (pendentes !== undefined) this.informarPendentes(sessao, inv.id, pendentes);
    return { inventario: this.resumoCurto(this.buscarInventario(inv.id)), resultados };
  }

  registrarUma(sessao, inventarioId, item) {
    const uuid = String(item.uuid);
    const t = agora();
    const existente = this.db.prepare('SELECT * FROM contagens WHERE uuid = ?').get(uuid);
    if (existente) {
      const total = this.db.prepare('SELECT quantidade FROM totais WHERE inventario_id = ? AND produto_id = ?').get(existente.inventario_id, existente.produto_id);
      return { resultado: { uuid, status: 'duplicada', produtoId: existente.produto_id, totalProduto: total ? arred4(total.quantidade) : null } };
    }
    if (this.db.prepare('SELECT 1 FROM contagens_recusadas WHERE uuid = ?').get(uuid)) {
      return { resultado: { uuid, status: 'recusada', motivo: 'Registro já recusado antes: o inventário não estava aberto.' } };
    }
    // Inventário reconsultado DENTRO da transação: nada é somado depois do encerramento.
    const inv = this.db.prepare('SELECT * FROM inventarios WHERE id = ?').get(inventarioId);
    if (inv.status !== 'ABERTO') {
      const motivo = inv.status === 'ENCERRADO' ? 'Inventário já encerrado: registro guardado para auditoria, mas não somado.' : 'Inventário cancelado: registro guardado para auditoria, mas não somado.';
      this.db.prepare('INSERT INTO contagens_recusadas (uuid, inventario_id, motivo, dados_json, usuario_id, dispositivo_id, recebido_em) VALUES (?,?,?,?,?,?,?)')
        .run(uuid, inventarioId, motivo, JSON.stringify(item), sessao.usuario_id, sessao.dispositivo_id, t);
      return { resultado: { uuid, status: 'recusada', motivo } };
    }

    let produtoId;
    let fator;
    let quantidadeLida;
    let quantidade;
    let estornaUuid = null;
    const tipo = item.tipo || 'CONTAGEM';
    if (tipo === 'ESTORNO') {
      const origem = this.db.prepare('SELECT * FROM contagens WHERE uuid = ?').get(String(item.estornaUuid));
      if (!origem || origem.inventario_id !== inventarioId || origem.tipo !== 'CONTAGEM') {
        throw new ErroRegra('Contagem a desfazer não encontrada neste inventário.');
      }
      if (origem.usuario_id !== sessao.usuario_id && !sessao.admin) {
        throw new ErroRegra('Só quem fez a contagem (ou um administrador) pode desfazê-la.', 403);
      }
      if (this.db.prepare('SELECT 1 FROM contagens WHERE estorna_uuid = ?').get(origem.uuid)) {
        throw new ErroRegra('Esta contagem já foi desfeita.', 409);
      }
      produtoId = origem.produto_id;
      fator = origem.fator;
      quantidadeLida = -origem.quantidade_lida;
      quantidade = -origem.quantidade;
      estornaUuid = origem.uuid;
    } else {
      produtoId = Number(item.produtoId);
      fator = item.fator === undefined || item.fator === null ? 1 : Number(item.fator);
      quantidadeLida = Number(item.quantidadeLida);
      // A quantidade em unidades é SEMPRE calculada aqui (não confiamos no cálculo do aparelho).
      quantidade = arred4(quantidadeLida * fator);
      this.salvarProduto(item, t);
    }

    const ins = this.db.prepare(`INSERT INTO contagens (uuid, inventario_id, produto_id, tipo, estorna_uuid, ean_lido, fator, quantidade_lida, quantidade,
        usuario_id, usuario_nome, dispositivo_id, dispositivo_nome, lido_em, recebido_em) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`)
      .run(uuid, inventarioId, produtoId, tipo, estornaUuid, item.eanLido ? String(item.eanLido).slice(0, 30) : null, fator, quantidadeLida, quantidade,
        sessao.usuario_id, sessao.usuario_nome, sessao.dispositivo_id, sessao.dispositivo_nome,
        item.lidoEm ? String(item.lidoEm).slice(0, 40) : null, t);

    // Soma atômica no total do produto (mesma transação da contagem).
    this.db.prepare(`INSERT INTO totais (inventario_id, produto_id, quantidade, registros, primeira_em, ultima_em) VALUES (?,?,?,1,?,?)
      ON CONFLICT (inventario_id, produto_id) DO UPDATE SET quantidade = round(totais.quantidade + excluded.quantidade, 4),
        registros = totais.registros + 1, ultima_em = excluded.ultima_em`)
      .run(inventarioId, produtoId, quantidade, t, t);

    this.db.prepare(`INSERT INTO participantes (inventario_id, usuario_id, usuario_nome, dispositivo_id, dispositivo_nome, entrou_em, ultimo_contato_em, ultimo_envio_em)
      VALUES (?,?,?,?,?,?,?,?) ON CONFLICT (inventario_id, usuario_id, dispositivo_id) DO UPDATE SET ultimo_contato_em = excluded.ultimo_contato_em, ultimo_envio_em = excluded.ultimo_envio_em`)
      .run(inventarioId, sessao.usuario_id, sessao.usuario_nome, sessao.dispositivo_id, sessao.dispositivo_nome, t, t, t);

    const total = this.db.prepare('SELECT quantidade FROM totais WHERE inventario_id = ? AND produto_id = ?').get(inventarioId, produtoId).quantidade;
    return {
      resultado: { uuid, status: 'gravada', id: Number(ins.lastInsertRowid), produtoId, quantidade, totalProduto: arred4(total) },
      diario: { id: Number(ins.lastInsertRowid), uuid, inventarioId, produtoId, tipo, estornaUuid, eanLido: item.eanLido ?? null, fator, quantidadeLida, quantidade,
        usuarioId: sessao.usuario_id, usuario: sessao.usuario_nome, dispositivoId: sessao.dispositivo_id, lidoEm: item.lidoEm ?? null, recebidoEm: t },
    };
  }

  // ------------------------------------------------------------------ consultas

  painel(inventarioId) {
    const inv = this.buscarInventario(inventarioId);
    const ultimas = this.db.prepare(`SELECT c.id, c.uuid, c.tipo, c.produto_id, p.descricao, c.ean_lido, c.fator, c.quantidade_lida, c.quantidade,
        c.usuario_nome, c.dispositivo_nome, c.dispositivo_id, c.recebido_em
      FROM contagens c LEFT JOIN produtos p ON p.produto_id = c.produto_id
      WHERE c.inventario_id = ? ORDER BY c.id DESC LIMIT 30`).all(inv.id);
    const recentes = this.db.prepare(`SELECT t.produto_id, p.descricao, p.ean_exportacao, t.quantidade, t.registros, t.ultima_em
      FROM totais t LEFT JOIN produtos p ON p.produto_id = t.produto_id
      WHERE t.inventario_id = ? ORDER BY t.ultima_em DESC LIMIT 15`).all(inv.id);
    const participantes = this.db.prepare(`SELECT usuario_id, usuario_nome, dispositivo_id, dispositivo_nome, entrou_em, ultimo_contato_em, ultimo_envio_em, pendentes_informados,
        (SELECT COUNT(*) FROM contagens c WHERE c.inventario_id = pa.inventario_id AND c.usuario_id = pa.usuario_id AND c.dispositivo_id = pa.dispositivo_id) AS registros
      FROM participantes pa WHERE inventario_id = ? ORDER BY ultimo_contato_em DESC`).all(inv.id);
    return {
      inventario: this.resumoCurto(inv),
      ultimasMovimentacoes: ultimas.map((u) => ({
        id: u.id, uuid: u.uuid, tipo: u.tipo, produtoId: u.produto_id, descricao: u.descricao, eanLido: u.ean_lido, fator: u.fator,
        quantidadeLida: u.quantidade_lida, quantidade: u.quantidade, usuario: u.usuario_nome, dispositivo: u.dispositivo_nome || u.dispositivo_id, recebidoEm: u.recebido_em,
      })),
      produtosRecentes: recentes.map((r) => ({ produtoId: r.produto_id, descricao: r.descricao, ean: r.ean_exportacao, quantidade: r.quantidade, registros: r.registros, ultimaEm: r.ultima_em })),
      participantes: participantes.map((p) => ({
        usuarioId: p.usuario_id, usuario: p.usuario_nome, dispositivoId: p.dispositivo_id, dispositivo: p.dispositivo_nome, entrouEm: p.entrou_em,
        ultimoContatoEm: p.ultimo_contato_em, ultimoEnvioEm: p.ultimo_envio_em, pendentes: p.pendentes_informados, registros: p.registros,
      })),
      recusadas: this.db.prepare('SELECT COUNT(*) n FROM contagens_recusadas WHERE inventario_id = ?').get(inv.id).n,
    };
  }

  produtos(inventarioId, { busca, start = 0, count = 50 } = {}) {
    const inv = this.buscarInventario(inventarioId);
    const filtros = ['t.inventario_id = ?'];
    const params = [inv.id];
    const b = String(busca || '').trim();
    if (b) {
      if (/^\d+$/.test(b)) {
        filtros.push('(t.produto_id = ? OR p.ean_exportacao LIKE ? OR p.codigos_json LIKE ?)');
        params.push(Number(b), `%${b}%`, `%${b}%`);
      } else {
        filtros.push('p.descricao LIKE ?');
        params.push(`%${b}%`);
      }
    }
    const where = filtros.join(' AND ');
    const total = this.db.prepare(`SELECT COUNT(*) n FROM totais t LEFT JOIN produtos p ON p.produto_id = t.produto_id WHERE ${where}`).get(...params).n;
    const itens = this.db.prepare(`SELECT t.produto_id, p.descricao, p.codigo_interno, p.ean_exportacao, p.unidade, t.quantidade, t.registros, t.ultima_em
      FROM totais t LEFT JOIN produtos p ON p.produto_id = t.produto_id WHERE ${where}
      ORDER BY p.descricao COLLATE NOCASE LIMIT ? OFFSET ?`).all(...params, Math.min(Number(count) || 50, 500), Math.max(Number(start) || 0, 0));
    return {
      total,
      itens: itens.map((i) => ({ produtoId: i.produto_id, descricao: i.descricao, codigoInterno: i.codigo_interno, ean: i.ean_exportacao, unidade: i.unidade, quantidade: i.quantidade, registros: i.registros, ultimaEm: i.ultima_em })),
    };
  }

  produtoDetalhe(inventarioId, produtoId) {
    const inv = this.buscarInventario(inventarioId);
    const p = this.db.prepare('SELECT * FROM produtos WHERE produto_id = ?').get(Number(produtoId));
    const t = this.db.prepare('SELECT * FROM totais WHERE inventario_id = ? AND produto_id = ?').get(inv.id, Number(produtoId));
    if (!t) throw new ErroRegra('Produto ainda não contado neste inventário.', 404);
    const historico = this.db.prepare('SELECT * FROM contagens WHERE inventario_id = ? AND produto_id = ? ORDER BY id').all(inv.id, Number(produtoId));
    const codigos = p?.codigos_json ? JSON.parse(p.codigos_json) : [];
    return {
      produtoId: Number(produtoId),
      descricao: p?.descricao,
      codigoInterno: p?.codigo_interno,
      ean: p?.ean_exportacao,
      codigos,
      unidade: p?.unidade,
      quantidade: t.quantidade,
      historico: historico.map((h) => ({
        id: h.id, uuid: h.uuid, tipo: h.tipo, estornaUuid: h.estorna_uuid, eanLido: h.ean_lido, fator: h.fator, quantidadeLida: h.quantidade_lida, quantidade: h.quantidade,
        usuarioId: h.usuario_id, usuario: h.usuario_nome, dispositivoId: h.dispositivo_id, dispositivo: h.dispositivo_nome, lidoEm: h.lido_em, recebidoEm: h.recebido_em,
        desfeita: !!historico.find((x) => x.estorna_uuid === h.uuid),
      })),
      funcionarios: [...new Set(historico.map((h) => h.usuario_nome))],
      dispositivos: [...new Set(historico.map((h) => h.dispositivo_nome || h.dispositivo_id))],
    };
  }

  // ------------------------------------------------------------------ encerramento

  encerrar(sessao, inventarioId, { forcar = false } = {}) {
    this.exigirAdmin(sessao);
    const inv = this.buscarInventario(inventarioId);
    if (inv.status !== 'ABERTO') throw new ErroRegra('Só um inventário aberto pode ser encerrado.', 409);
    // 1. Registros pendentes conhecidos (informados pelos celulares nas últimas sincronizações).
    const comPendentes = this.db.prepare('SELECT usuario_nome, dispositivo_nome, dispositivo_id, pendentes_informados, ultimo_contato_em FROM participantes WHERE inventario_id = ? AND pendentes_informados > 0')
      .all(inv.id).map((p) => ({ usuario: p.usuario_nome, dispositivo: p.dispositivo_nome || p.dispositivo_id, pendentes: p.pendentes_informados, ultimoContatoEm: p.ultimo_contato_em }));
    if (comPendentes.length && !forcar) {
      throw new ErroRegra('Há celulares com contagens ainda não enviadas. Peça para abrirem o app com internet e aguarde, ou confirme o encerramento mesmo assim.', 409,
        { codigo: 'PENDENTES', celulares: comPendentes });
    }
    return transacao(this.db, () => {
      // 2-4. Consolidação final: confere os totais contra o histórico e bloqueia novas contagens.
      const divergentes = this.db.prepare(`SELECT t.produto_id, t.quantidade, (SELECT round(SUM(c.quantidade),4) FROM contagens c WHERE c.inventario_id = t.inventario_id AND c.produto_id = t.produto_id) soma
        FROM totais t WHERE t.inventario_id = ?`).all(inv.id).filter((d) => Math.abs(d.quantidade - d.soma) > 1e-6);
      for (const d of divergentes) {
        this.db.prepare('UPDATE totais SET quantidade = ? WHERE inventario_id = ? AND produto_id = ?').run(d.soma, inv.id, d.produto_id);
      }
      this.db.prepare("UPDATE inventarios SET status = 'ENCERRADO', encerrado_em = ?, encerrado_por_id = ?, encerrado_por_nome = ? WHERE id = ?")
        .run(agora(), sessao.usuario_id, sessao.usuario_nome, inv.id);
      this.auditar(sessao, 'INVENTARIO_ENCERRADO', inv.id, { forcado: !!forcar, pendentesInformados: comPendentes, totaisCorrigidos: divergentes.length });
      return { inventario: this.resumoCurto(this.buscarInventario(inv.id)), avisos: comPendentes, totaisCorrigidos: divergentes.length };
    });
  }

  cancelar(sessao, inventarioId, { motivo }) {
    this.exigirAdmin(sessao);
    const inv = this.buscarInventario(inventarioId);
    if (inv.status !== 'ABERTO') throw new ErroRegra('Só um inventário aberto pode ser cancelado.', 409);
    const m = String(motivo || '').trim();
    if (m.length < 5) throw new ErroRegra('Informe o motivo do cancelamento.');
    this.db.prepare("UPDATE inventarios SET status = 'CANCELADO', cancelado_em = ?, cancelado_por_id = ?, cancelado_por_nome = ?, motivo_cancelamento = ? WHERE id = ? AND status = 'ABERTO'")
      .run(agora(), sessao.usuario_id, sessao.usuario_nome, m.slice(0, 300), inv.id);
    this.auditar(sessao, 'INVENTARIO_CANCELADO', inv.id, { motivo: m });
    return this.resumoCurto(this.buscarInventario(inv.id));
  }

  // ------------------------------------------------------------------ arquivo de coletor

  consolidadoParaExportar(inventarioId) {
    return this.db.prepare(`SELECT t.produto_id, p.descricao, p.ean_exportacao, t.quantidade
      FROM totais t LEFT JOIN produtos p ON p.produto_id = t.produto_id
      WHERE t.inventario_id = ? ORDER BY t.produto_id`).all(inventarioId);
  }

  gerarExportacao(sessao, inventarioId, { formato = FORMATO_PADRAO } = {}) {
    this.exigirAdmin(sessao);
    const inv = this.buscarInventario(inventarioId);
    if (inv.status !== 'ENCERRADO') throw new ErroRegra('Encerre o inventário antes de gerar o arquivo.', 409);
    if (!FORMATOS[formato]) throw new ErroRegra('Formato de coletor inválido.');
    const consolidado = this.consolidadoParaExportar(inv.id);
    const zerados = consolidado.filter((c) => !(c.quantidade > 0));
    const itens = consolidado.filter((c) => c.quantidade > 0).map((c) => ({ produtoId: c.produto_id, descricao: c.descricao, ean: c.ean_exportacao, quantidade: c.quantidade }));
    const r = gerarArquivo(formato, itens);
    // Conferência: relê o arquivo e compara com o consolidado antes de liberar.
    const relido = lerArquivo(formato, r.conteudo);
    if (relido.length !== r.linhas.length) throw new Error('Conferência do arquivo falhou (número de linhas).');
    const esperado = new Map(itens.filter((i) => !r.naoExportados.find((n) => n.produtoId === i.produtoId)).map((i) => [String(i.ean).padStart(14, '0'), i.quantidade]));
    for (const l of relido) {
      if (!esperado.has(l.ean) || Math.abs(esperado.get(l.ean) - l.quantidade) > 1e-6) throw new Error(`Conferência do arquivo falhou no código ${l.ean}.`);
    }

    const dataTexto = agora().replace(/[-:]/g, '').replace('T', '-').slice(0, 15);
    const nomeSeguro = inv.nome.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[^A-Za-z0-9]+/g, '-').replace(/^-|-$/g, '').slice(0, 40) || 'inventario';
    const nomeDownload = `${r.formato.nomeBase}_INV${inv.id}_${nomeSeguro}_${dataTexto}.txt`;
    const caminho = path.join(this.config.pastaExportacoes, nomeDownload);
    fs.writeFileSync(caminho, r.conteudo, { encoding: 'ascii', flag: 'wx' });
    // Relatório de conferência (CSV para Excel), ao lado do arquivo.
    const csv = ['produto_id;descricao;ean_exportado;quantidade;situacao']
      .concat(consolidado.map((c) => {
        const ne = r.naoExportados.find((n) => n.produtoId === c.produto_id);
        const sit = !(c.quantidade > 0) ? 'NAO EXPORTADO: total zero (contagens desfeitas)' : ne ? `NAO EXPORTADO: ${ne.motivo}` : 'EXPORTADO';
        return [c.produto_id, `"${String(c.descricao || '').replace(/"/g, '""')}"`, c.ean_exportacao || '', String(c.quantidade).replace('.', ','), sit].join(';');
      })).join('\r\n');
    fs.writeFileSync(caminho.replace(/\.txt$/, '_conferencia.csv'), '﻿' + csv, 'utf8');

    const sha = crypto.createHash('sha256').update(r.conteudo).digest('hex');
    const linkToken = crypto.randomBytes(18).toString('base64url');
    const expira = new Date(Date.now() + 2 * 3600_000).toISOString();
    const ins = this.db.prepare(`INSERT INTO exportacoes (inventario_id, formato, arquivo, nome_download, produtos, nao_exportados, sha256, gerado_em, gerado_por_id, gerado_por_nome, link_token, link_expira_em)
      VALUES (?,?,?,?,?,?,?,?,?,?,?,?)`).run(inv.id, formato, caminho, nomeDownload, r.linhas.length, r.naoExportados.length + zerados.length, sha, agora(), sessao.usuario_id, sessao.usuario_nome, hash(linkToken), expira);
    this.auditar(sessao, 'ARQUIVO_GERADO', inv.id, { formato, arquivo: nomeDownload, produtos: r.linhas.length, naoExportados: r.naoExportados.length, sha256: sha });
    return {
      exportacaoId: Number(ins.lastInsertRowid),
      inventario: this.resumoCurto(inv),
      nomeArquivo: nomeDownload,
      formato,
      formatoDescricao: r.formato.descricao,
      tipoImportacao: 'SUBSTITUIR',
      geradoEm: agora(),
      produtosExportados: r.linhas.length,
      naoExportados: r.naoExportados.map((n) => ({ produtoId: n.produtoId, descricao: n.descricao, quantidade: n.quantidade, motivo: n.motivo }))
        .concat(zerados.map((z) => ({ produtoId: z.produto_id, descricao: z.descricao, quantidade: z.quantidade, motivo: 'total zero (contagens desfeitas)' }))),
      sha256: sha,
      linkTemporario: `/d/${linkToken}`,
      linkExpiraEm: expira,
    };
  }

  listarExportacoes(inventarioId) {
    return this.db.prepare('SELECT id, formato, nome_download, produtos, nao_exportados, sha256, gerado_em, gerado_por_nome FROM exportacoes WHERE inventario_id = ? ORDER BY id DESC')
      .all(Number(inventarioId)).map((e) => ({ id: e.id, formato: e.formato, nomeArquivo: e.nome_download, produtosExportados: e.produtos, naoExportados: e.nao_exportados, sha256: e.sha256, geradoEm: e.gerado_em, geradoPor: e.gerado_por_nome }));
  }

  exportacaoPorId(id) {
    const e = this.db.prepare('SELECT * FROM exportacoes WHERE id = ?').get(Number(id));
    if (!e) throw new ErroRegra('Arquivo não encontrado.', 404);
    return e;
  }

  exportacaoPorLink(token) {
    const e = this.db.prepare('SELECT * FROM exportacoes WHERE link_token = ?').get(hash(String(token)));
    if (!e || e.link_expira_em < agora()) throw new ErroRegra('Link expirado ou inválido. Gere um novo link no app.', 404);
    return e;
  }

  novoLink(sessao, exportacaoId) {
    this.exigirAdmin(sessao);
    const e = this.exportacaoPorId(exportacaoId);
    const linkToken = crypto.randomBytes(18).toString('base64url');
    const expira = new Date(Date.now() + 2 * 3600_000).toISOString();
    this.db.prepare('UPDATE exportacoes SET link_token = ?, link_expira_em = ? WHERE id = ?').run(hash(linkToken), expira, e.id);
    return { linkTemporario: `/d/${linkToken}`, linkExpiraEm: expira };
  }
}
