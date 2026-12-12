// Módulo 4 — Recebimento e conferência de notas fiscais de entrada.
//
// O servidor guarda a conferência de cada nota (uma linha por nota do Varejo Fácil), os itens
// previstos, cada quantidade confirmada nos celulares (eventos com uuid UNIQUE: reenvio não
// duplica), a trava de quem está conferindo, o log de alterações e a fotografia imutável de cada
// finalização. NADA aqui fala com o Varejo Fácil nem movimenta estoque: a conferência é separada
// do lançamento fiscal da nota.
import { transacao } from './db.mjs';
import { ErroRegra } from './inventario.mjs';

const agora = () => new Date().toISOString();
const UUID_OK = /^[A-Za-z0-9_-]{8,64}$/;
const MAX_QUANTIDADE = 1_000_000;
const MAX_ITENS = 3000;
export const SEQ_EXTRA_INICIO = 1000;
const TOL = 0.00005;

export function arred(v) {
  return Math.round((Number(v) + Number.EPSILON) * 10000) / 10000;
}

/** OK (confere), PENDENTE (nada conferido), PARCIAL (falta ainda), EXCESSO (passou do previsto). */
export function statusItem(previsto, conferido) {
  const p = Number(previsto) || 0;
  const c = Number(conferido) || 0;
  if (Math.abs(c - p) <= TOL) return 'OK';
  if (c > p) return 'EXCESSO';
  if (c <= TOL) return 'PENDENTE';
  return 'PARCIAL';
}

/** Resumo da conferência a partir dos itens (mesma regra no app e no relatório). */
export function resumir(itens) {
  const r = {
    itens: itens.length, ok: 0, pendentes: 0, parciais: 0, excesso: 0, foraDaNota: 0, naoCadastrados: 0,
    unidadesPrevistas: 0, unidadesConferidas: 0, faltante: 0, excedente: 0, valorFaltante: 0, valorExcedente: 0,
    itensComFalta: 0, itensComExcesso: 0,
  };
  for (const i of itens) {
    const s = statusItem(i.previsto, i.conferido);
    if (s === 'OK') r.ok++;
    else if (s === 'PENDENTE') r.pendentes++;
    else if (s === 'PARCIAL') r.parciais++;
    else r.excesso++;
    if (i.fora_da_nota ?? i.foraDaNota) r.foraDaNota++;
    if (!(i.cadastrado ?? true)) r.naoCadastrados++;
    r.unidadesPrevistas += Number(i.previsto) || 0;
    r.unidadesConferidas += Number(i.conferido) || 0;
    const dif = (Number(i.conferido) || 0) - (Number(i.previsto) || 0);
    const porEmb = Number(i.itens_por_embalagem ?? i.itensPorEmbalagem) || 1;
    const vu = Number(i.valor_unitario ?? i.valorUnitario);
    const valorUn = Number.isFinite(vu) && vu > 0 ? vu / porEmb : 0;
    if (dif < -TOL) { r.faltante += -dif; r.valorFaltante += -dif * valorUn; r.itensComFalta++; }
    if (dif > TOL) { r.excedente += dif; r.valorExcedente += dif * valorUn; r.itensComExcesso++; }
  }
  for (const k of ['unidadesPrevistas', 'unidadesConferidas', 'faltante', 'excedente']) r[k] = arred(r[k]);
  r.valorFaltante = Math.round(r.valorFaltante * 100) / 100;
  r.valorExcedente = Math.round(r.valorExcedente * 100) / 100;
  r.divergencias = r.itensComFalta + r.itensComExcesso;
  r.confere = r.divergencias === 0;
  return r;
}

const texto = (v, max = 200) => (v === undefined || v === null || v === '' ? null : String(v).trim().slice(0, max) || null);
const numero = (v, padrao = null) => {
  if (v === undefined || v === null || v === '') return padrao;
  const n = Number(v);
  return Number.isFinite(n) ? n : padrao;
};

export class ServicoConferencia {
  constructor(db, config) {
    this.db = db;
    this.config = config;
    this.travaMs = (config.travaConferenciaMinutos ?? 20) * 60_000;
  }

  // ------------------------------------------------------------------ apoio

  log(sessao, conferenciaId, acao, detalhes) {
    this.db.prepare('INSERT INTO conferencia_log (conferencia_id, quando, usuario_id, usuario_nome, dispositivo_id, acao, detalhes) VALUES (?,?,?,?,?,?,?)')
      .run(conferenciaId, agora(), sessao?.usuario_id ?? null, sessao?.usuario_nome ?? null, sessao?.dispositivo_id ?? null, acao,
        detalhes ? JSON.stringify(detalhes) : null);
  }

  buscar(id) {
    const c = this.db.prepare('SELECT * FROM conferencias WHERE id = ?').get(Number(id));
    if (!c) throw new ErroRegra('Conferência não encontrada.', 404);
    return c;
  }

  ehDono(c, sessao) {
    return c.trava_usuario_id === sessao.usuario_id && c.trava_dispositivo_id === sessao.dispositivo_id;
  }

  travaValida(c) {
    return !!(c.trava_usuario_id && c.trava_ate && c.trava_ate > agora());
  }

  infoTrava(c) {
    if (!this.travaValida(c)) return null;
    return { usuarioId: c.trava_usuario_id, usuario: c.trava_usuario_nome, dispositivoId: c.trava_dispositivo_id, dispositivo: c.trava_dispositivo_nome, ate: c.trava_ate };
  }

  travar(c, sessao) {
    const ate = new Date(Date.now() + this.travaMs).toISOString();
    this.db.prepare('UPDATE conferencias SET trava_usuario_id = ?, trava_usuario_nome = ?, trava_dispositivo_id = ?, trava_dispositivo_nome = ?, trava_ate = ? WHERE id = ?')
      .run(sessao.usuario_id, sessao.usuario_nome, sessao.dispositivo_id, sessao.dispositivo_nome ?? null, ate, c.id);
  }

  erroTravada(c, sessao) {
    const t = this.infoTrava(c);
    const mesmoUsuario = t.usuarioId === sessao.usuario_id;
    return new ErroRegra(
      mesmoUsuario
        ? `Você já está conferindo esta nota em outro celular (${t.dispositivo || t.dispositivoId}).`
        : `A nota está sendo conferida por ${t.usuario} (${t.dispositivo || 'outro celular'}).`,
      409, { codigo: 'TRAVADA', trava: t, conferenciaId: c.id },
    );
  }

  itensDe(conferenciaId) {
    return this.db.prepare('SELECT * FROM conferencia_itens WHERE conferencia_id = ? ORDER BY sequencial').all(conferenciaId);
  }

  itemJson(i) {
    return {
      sequencial: i.sequencial,
      itemVfId: i.item_vf_id,
      produtoId: i.produto_id,
      descricao: i.descricao,
      descricaoXml: i.descricao_xml,
      codigoInterno: i.codigo_interno,
      ean: i.ean,
      eans: i.eans_json ? JSON.parse(i.eans_json) : [],
      eanXml: i.ean_xml,
      codigoFornecedor: i.codigo_fornecedor,
      unidade: i.unidade,
      unidadeXml: i.unidade_xml,
      ncm: i.ncm,
      qtdEmbalagens: i.qtd_embalagens,
      itensPorEmbalagem: i.itens_por_embalagem,
      previsto: i.previsto,
      valorUnitario: i.valor_unitario,
      cadastrado: !!i.cadastrado,
      foraDaNota: !!i.fora_da_nota,
      conferido: arred(i.conferido),
      registros: i.registros,
      ultimaEm: i.ultima_em,
      status: statusItem(i.previsto, i.conferido),
    };
  }

  cabecalho(c) {
    return {
      id: c.id,
      notaId: c.nota_id,
      numeroNota: c.numero_nota,
      serie: c.serie,
      chave: c.chave,
      fornecedorId: c.fornecedor_id,
      fornecedor: c.fornecedor_nome,
      cnpj: c.fornecedor_cnpj,
      dataEmissao: c.data_emissao,
      dataEntrada: c.data_entrada,
      situacaoVf: c.situacao_vf,
      valorTotal: c.valor_total,
      status: c.status,
      versao: c.versao,
      iniciadaEm: c.iniciada_em,
      iniciadaPor: c.iniciada_por_nome,
      finalizadaEm: c.finalizada_em,
      finalizadaPor: c.finalizada_por_nome,
      reaberturas: c.reaberturas,
      atualizadaEm: c.atualizada_em,
      trava: this.infoTrava(c),
    };
  }

  detalhe(id, sessao) {
    const c = this.buscar(id);
    const itens = this.itensDe(c.id);
    const finalizacoes = this.db.prepare('SELECT id, numero, finalizada_em, finalizada_por_nome, observacao, com_divergencia FROM conferencia_finalizacoes WHERE conferencia_id = ? ORDER BY numero')
      .all(c.id).map((f) => ({ id: f.id, numero: f.numero, finalizadaEm: f.finalizada_em, finalizadaPor: f.finalizada_por_nome, observacao: f.observacao, comDivergencia: !!f.com_divergencia }));
    const participantes = this.db.prepare('SELECT DISTINCT usuario_nome FROM conferencia_eventos WHERE conferencia_id = ? ORDER BY usuario_nome').all(c.id).map((x) => x.usuario_nome);
    return {
      conferencia: this.cabecalho(c),
      souDono: sessao ? this.ehDono(c, sessao) : false,
      itens: itens.map((i) => this.itemJson(i)),
      resumo: resumir(itens),
      participantes,
      finalizacoes,
    };
  }

  // ------------------------------------------------------------------ iniciar / continuar

  validarNota(nota) {
    const notaId = numero(nota?.id);
    if (!Number.isInteger(notaId) || notaId <= 0) throw new ErroRegra('Nota fiscal inválida (id).');
    const numeroNota = texto(nota.numeroNota, 20);
    if (!numeroNota) throw new ErroRegra('Nota fiscal sem número.');
    return {
      nota_id: notaId,
      numero_nota: numeroNota,
      serie: texto(nota.serie, 5),
      chave: texto(nota.chave, 44),
      fornecedor_id: numero(nota.fornecedorId),
      fornecedor_nome: texto(nota.fornecedor, 150),
      fornecedor_cnpj: texto(nota.cnpj, 20),
      data_emissao: texto(nota.dataEmissao, 30),
      data_entrada: texto(nota.dataEntrada, 30),
      situacao_vf: texto(nota.situacao, 40),
      valor_total: numero(nota.valorTotal),
    };
  }

  validarItens(itens) {
    if (!Array.isArray(itens) || !itens.length) throw new ErroRegra('A nota não tem itens para conferir.');
    if (itens.length > MAX_ITENS) throw new ErroRegra('Nota com itens demais.');
    const vistos = new Set();
    return itens.map((i) => {
      const seq = numero(i.sequencial);
      if (!Number.isInteger(seq) || seq < 1 || seq >= SEQ_EXTRA_INICIO) throw new ErroRegra(`Item com sequencial inválido (${i.sequencial}).`);
      if (vistos.has(seq)) throw new ErroRegra(`Sequencial repetido na nota (${seq}).`);
      vistos.add(seq);
      const qtdEmb = numero(i.qtdEmbalagens, 0);
      const porEmb = numero(i.itensPorEmbalagem, 1) > 0 ? numero(i.itensPorEmbalagem, 1) : 1;
      const previsto = numero(i.previsto, arred(qtdEmb * porEmb));
      if (!(previsto >= 0) || previsto > MAX_QUANTIDADE) throw new ErroRegra(`Quantidade prevista inválida no item ${seq}.`);
      const eans = Array.isArray(i.eans) ? i.eans.map((e) => texto(e, 20)).filter(Boolean).slice(0, 30) : [];
      return {
        sequencial: seq,
        item_vf_id: numero(i.itemVfId),
        produto_id: numero(i.produtoId),
        descricao: texto(i.descricao, 200),
        codigo_interno: texto(i.codigoInterno, 30),
        ean: texto(i.ean, 20),
        eans_json: eans.length ? JSON.stringify(eans) : null,
        codigo_fornecedor: texto(i.codigoFornecedor, 60),
        unidade: texto(i.unidade, 10),
        ncm: texto(i.ncm, 10),
        qtd_embalagens: qtdEmb,
        itens_por_embalagem: porEmb,
        previsto: arred(previsto),
        valor_unitario: numero(i.valorUnitario),
        cadastrado: i.cadastrado === false || !numero(i.produtoId) ? 0 : 1,
      };
    });
  }

  /**
   * Inicia a conferência da nota (ou continua a que já existe). Trava a nota para este
   * usuário/celular. Se outra pessoa estiver conferindo, recusa (409 TRAVADA) — a não ser que
   * o usuário peça explicitamente para assumir.
   */
  iniciar(sessao, { nota, itens, assumir } = {}) {
    const cab = this.validarNota(nota);
    const lista = this.validarItens(itens);
    return transacao(this.db, () => {
      const t = agora();
      let c = this.db.prepare('SELECT * FROM conferencias WHERE nota_id = ?').get(cab.nota_id);
      if (!c) {
        const r = this.db.prepare(`INSERT INTO conferencias (nota_id, numero_nota, serie, chave, fornecedor_id, fornecedor_nome, fornecedor_cnpj,
            data_emissao, data_entrada, situacao_vf, valor_total, loja_id, status, iniciada_em, iniciada_por_id, iniciada_por_nome, atualizada_em)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,'ABERTA',?,?,?,?)`)
          .run(cab.nota_id, cab.numero_nota, cab.serie, cab.chave, cab.fornecedor_id, cab.fornecedor_nome, cab.fornecedor_cnpj,
            cab.data_emissao, cab.data_entrada, cab.situacao_vf, cab.valor_total, this.config.lojaId, t, sessao.usuario_id, sessao.usuario_nome, t);
        const id = Number(r.lastInsertRowid);
        const ins = this.db.prepare(`INSERT INTO conferencia_itens (conferencia_id, sequencial, item_vf_id, produto_id, descricao, codigo_interno, ean, eans_json,
            codigo_fornecedor, unidade, ncm, qtd_embalagens, itens_por_embalagem, previsto, valor_unitario, cadastrado) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`);
        for (const i of lista) {
          ins.run(id, i.sequencial, i.item_vf_id, i.produto_id, i.descricao, i.codigo_interno, i.ean, i.eans_json, i.codigo_fornecedor,
            i.unidade, i.ncm, i.qtd_embalagens, i.itens_por_embalagem, i.previsto, i.valor_unitario, i.cadastrado);
        }
        c = this.buscar(id);
        this.travar(c, sessao);
        this.log(sessao, id, 'INICIO', { notaId: cab.nota_id, numeroNota: cab.numero_nota, itens: lista.length });
        return { criada: true, ...this.detalhe(id, sessao) };
      }

      if (c.status === 'FINALIZADA') {
        throw new ErroRegra(`A nota ${c.numero_nota} já foi conferida e finalizada por ${c.finalizada_por_nome} em ${c.finalizada_em}.`, 409,
          { codigo: 'FINALIZADA', conferenciaId: c.id });
      }
      if (this.travaValida(c) && !this.ehDono(c, sessao)) {
        if (!assumir) throw this.erroTravada(c, sessao);
        this.log(sessao, c.id, 'TRANSFERENCIA', { de: c.trava_usuario_nome, deDispositivo: c.trava_dispositivo_id });
      }
      // Atualiza dados descritivos dos itens (ex.: produto cadastrado depois no Varejo Fácil).
      const atual = new Map(this.itensDe(c.id).map((i) => [i.sequencial, i]));
      const upd = this.db.prepare(`UPDATE conferencia_itens SET item_vf_id = ?, produto_id = ?, descricao = ?, codigo_interno = ?, ean = ?, eans_json = ?,
          codigo_fornecedor = COALESCE(?, codigo_fornecedor), unidade = ?, ncm = ?, qtd_embalagens = ?, itens_por_embalagem = ?, previsto = ?, valor_unitario = ?, cadastrado = ?
          WHERE conferencia_id = ? AND sequencial = ?`);
      const mudancas = [];
      for (const i of lista) {
        const a = atual.get(i.sequencial);
        if (!a) {
          this.db.prepare(`INSERT INTO conferencia_itens (conferencia_id, sequencial, item_vf_id, produto_id, descricao, codigo_interno, ean, eans_json,
              codigo_fornecedor, unidade, ncm, qtd_embalagens, itens_por_embalagem, previsto, valor_unitario, cadastrado) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`)
            .run(c.id, i.sequencial, i.item_vf_id, i.produto_id, i.descricao, i.codigo_interno, i.ean, i.eans_json, i.codigo_fornecedor,
              i.unidade, i.ncm, i.qtd_embalagens, i.itens_por_embalagem, i.previsto, i.valor_unitario, i.cadastrado);
          mudancas.push({ sequencial: i.sequencial, novo: true });
          continue;
        }
        if (Math.abs(a.previsto - i.previsto) > TOL || a.produto_id !== i.produto_id) {
          mudancas.push({ sequencial: i.sequencial, previstoAntes: a.previsto, previsto: i.previsto, produtoAntes: a.produto_id, produto: i.produto_id });
        }
        upd.run(i.item_vf_id, i.produto_id, i.descricao, i.codigo_interno, i.ean, i.eans_json, i.codigo_fornecedor, i.unidade, i.ncm,
          i.qtd_embalagens, i.itens_por_embalagem, i.previsto, i.valor_unitario, i.cadastrado, c.id, i.sequencial);
      }
      this.db.prepare('UPDATE conferencias SET situacao_vf = COALESCE(?, situacao_vf), data_entrada = COALESCE(?, data_entrada), atualizada_em = ?, versao = versao + ? WHERE id = ?')
        .run(cab.situacao_vf, cab.data_entrada, t, mudancas.length ? 1 : 0, c.id);
      if (mudancas.length) this.log(sessao, c.id, 'ITENS_ATUALIZADOS', { mudancas });
      this.travar(c, sessao);
      this.log(sessao, c.id, 'CONTINUACAO', null);
      return { criada: false, ...this.detalhe(c.id, sessao) };
    });
  }

  /** Renova a trava (o celular chama enquanto a tela de conferência está aberta). */
  renovarTrava(sessao, id, { assumir } = {}) {
    return transacao(this.db, () => {
      const c = this.buscar(id);
      if (c.status !== 'ABERTA') throw new ErroRegra('A conferência não está aberta.', 409, { codigo: c.status });
      if (this.travaValida(c) && !this.ehDono(c, sessao)) {
        if (!assumir) throw this.erroTravada(c, sessao);
        this.log(sessao, c.id, 'TRANSFERENCIA', { de: c.trava_usuario_nome, deDispositivo: c.trava_dispositivo_id });
      }
      this.travar(c, sessao);
      return { ok: true, trava: this.infoTrava(this.buscar(id)), versao: c.versao };
    });
  }

  liberar(sessao, id) {
    const c = this.buscar(id);
    if (this.ehDono(c, sessao)) {
      this.db.prepare('UPDATE conferencias SET trava_usuario_id = NULL, trava_usuario_nome = NULL, trava_dispositivo_id = NULL, trava_dispositivo_nome = NULL, trava_ate = NULL WHERE id = ?').run(c.id);
      this.log(sessao, c.id, 'TRAVA_LIBERADA', null);
    }
    return { ok: true };
  }

  // ------------------------------------------------------------------ quantidades

  /**
   * Recebe as quantidades confirmadas no celular. Cada evento é gravado na sua própria transação
   * (com o total do item), então uma falha no meio do lote não perde nem duplica nada.
   * Eventos de um celular que perdeu a trava (ex.: ficou sem rede e outro assumiu) ainda são
   * aceitos enquanto a conferência estiver aberta: são quantidades reais, apenas registradas no log.
   */
  registrarEventos(sessao, id, eventos) {
    if (!Array.isArray(eventos) || !eventos.length) throw new ErroRegra('Nenhuma quantidade enviada.');
    if (eventos.length > 500) throw new ErroRegra('Lote grande demais (máximo 500).');
    const conf = this.buscar(id);
    const resultados = [];
    let foraDaTrava = 0;
    for (const e of eventos) {
      const r = transacao(this.db, () => this.registrarUm(sessao, conf.id, e));
      if (r.foraDaTrava) foraDaTrava++;
      resultados.push(r.resultado);
    }
    if (foraDaTrava) this.log(sessao, conf.id, 'EVENTOS_FORA_DA_TRAVA', { quantidade: foraDaTrava });
    const c = this.buscar(id);
    return { resultados, conferencia: this.cabecalho(c) };
  }

  validarEvento(e) {
    if (!e || typeof e !== 'object') return 'registro inválido';
    if (!UUID_OK.test(String(e.uuid || ''))) return 'identificador único (uuid) inválido';
    if (!['SOMA', 'DEFINIR'].includes(e.tipo || 'SOMA')) return 'tipo inválido';
    const q = Number(e.quantidade);
    if (!Number.isFinite(q) || Math.abs(q) >= MAX_QUANTIDADE) return 'quantidade inválida';
    if ((e.tipo || 'SOMA') === 'SOMA' && Math.abs(q) <= TOL) return 'quantidade zerada';
    if (e.tipo === 'DEFINIR' && q < 0) return 'quantidade negativa';
    const temSeq = Number.isInteger(Number(e.sequencial)) && Number(e.sequencial) >= 1;
    if (!temSeq && !e.extra) return 'item da nota não informado';
    return null;
  }

  registrarUm(sessao, conferenciaId, e) {
    const uuid = String(e?.uuid || '');
    const dup = UUID_OK.test(uuid) ? this.db.prepare('SELECT * FROM conferencia_eventos WHERE uuid = ?').get(uuid) : null;
    if (dup) {
      const item = this.db.prepare('SELECT conferido FROM conferencia_itens WHERE conferencia_id = ? AND sequencial = ?').get(dup.conferencia_id, dup.sequencial);
      return { resultado: { uuid, status: 'duplicada', sequencial: dup.sequencial, conferido: arred(item?.conferido ?? 0) } };
    }
    if (UUID_OK.test(uuid) && this.db.prepare('SELECT 1 FROM conferencia_eventos_recusados WHERE uuid = ?').get(uuid)) {
      return { resultado: { uuid, status: 'recusada', motivo: 'Registro já recusado antes: a conferência estava finalizada.' } };
    }
    const invalido = this.validarEvento(e);
    if (invalido) return { resultado: { uuid, status: 'invalida', motivo: invalido } };

    const c = this.buscar(conferenciaId);
    const t = agora();
    if (c.status !== 'ABERTA') {
      const motivo = `A conferência da nota ${c.numero_nota} já foi finalizada. Esta quantidade foi guardada, mas não foi somada.`;
      this.db.prepare('INSERT INTO conferencia_eventos_recusados (uuid, conferencia_id, motivo, dados_json, usuario_id, dispositivo_id, recebido_em) VALUES (?,?,?,?,?,?,?)')
        .run(uuid, c.id, motivo, JSON.stringify(e), sessao.usuario_id, sessao.dispositivo_id, t);
      return { resultado: { uuid, status: 'recusada', motivo } };
    }

    let item;
    if (e.extra && !(Number(e.sequencial) >= 1)) {
      item = this.itemExtra(c.id, e.extra);
      if (!item) return { resultado: { uuid, status: 'invalida', motivo: 'produto fora da nota sem identificação' } };
    } else {
      item = this.db.prepare('SELECT * FROM conferencia_itens WHERE conferencia_id = ? AND sequencial = ?').get(c.id, Number(e.sequencial));
      if (!item) return { resultado: { uuid, status: 'invalida', motivo: `item ${e.sequencial} não existe nesta nota` } };
    }

    const tipo = e.tipo || 'SOMA';
    const q = arred(Number(e.quantidade));
    const delta = tipo === 'DEFINIR' ? arred(q - item.conferido) : q;
    const total = arred(item.conferido + delta);
    if (total < -TOL) return { resultado: { uuid, status: 'invalida', motivo: 'o total do item ficaria negativo' } };

    this.db.prepare(`INSERT INTO conferencia_eventos (uuid, conferencia_id, sequencial, tipo, quantidade_informada, delta, total_apos, codigo_lido,
        usuario_id, usuario_nome, dispositivo_id, dispositivo_nome, lido_em, recebido_em) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)`)
      .run(uuid, c.id, item.sequencial, tipo, q, delta, Math.max(0, total), texto(e.codigoLido, 60), sessao.usuario_id, sessao.usuario_nome,
        sessao.dispositivo_id, sessao.dispositivo_nome ?? null, texto(e.lidoEm, 40), t);
    this.db.prepare('UPDATE conferencia_itens SET conferido = ?, registros = registros + 1, ultima_em = ? WHERE conferencia_id = ? AND sequencial = ?')
      .run(Math.max(0, total), t, c.id, item.sequencial);
    this.db.prepare('UPDATE conferencias SET versao = versao + 1, atualizada_em = ? WHERE id = ?').run(t, c.id);
    const dono = this.ehDono(c, sessao);
    if (dono) this.travar(c, sessao);
    return {
      foraDaTrava: !dono && this.travaValida(c),
      resultado: { uuid, status: 'gravada', sequencial: item.sequencial, conferido: arred(Math.max(0, total)), previsto: item.previsto, statusItem: statusItem(item.previsto, Math.max(0, total)) },
    };
  }

  /** Produto lido que não está na nota: vira um item "fora da nota" (previsto 0 = excesso). */
  itemExtra(conferenciaId, extra) {
    const produtoId = numero(extra.produtoId);
    const ean = texto(extra.ean, 20);
    const chave = produtoId ? `P${produtoId}` : ean ? `E${ean}` : null;
    if (!chave) return null;
    let item = this.db.prepare('SELECT * FROM conferencia_itens WHERE conferencia_id = ? AND chave_extra = ?').get(conferenciaId, chave);
    if (item) return item;
    if (produtoId) {
      // Se o produto está na nota, conta no item da nota.
      item = this.db.prepare('SELECT * FROM conferencia_itens WHERE conferencia_id = ? AND produto_id = ? AND fora_da_nota = 0 ORDER BY sequencial LIMIT 1').get(conferenciaId, produtoId);
      if (item) return item;
    }
    const seq = Math.max(SEQ_EXTRA_INICIO - 1, this.db.prepare('SELECT COALESCE(MAX(sequencial), 0) m FROM conferencia_itens WHERE conferencia_id = ?').get(conferenciaId).m) + 1;
    this.db.prepare(`INSERT INTO conferencia_itens (conferencia_id, sequencial, produto_id, descricao, codigo_interno, ean, unidade, previsto, cadastrado, fora_da_nota, chave_extra)
        VALUES (?,?,?,?,?,?,?,0,?,1,?)`)
      .run(conferenciaId, seq, produtoId, texto(extra.descricao, 200) || (ean ? `Código ${ean}` : `Produto ${produtoId}`), texto(extra.codigoInterno, 30), ean,
        texto(extra.unidade, 10), produtoId ? 1 : 0, chave);
    this.log(null, conferenciaId, 'ITEM_FORA_DA_NOTA', { sequencial: seq, produtoId, ean });
    return this.db.prepare('SELECT * FROM conferencia_itens WHERE conferencia_id = ? AND sequencial = ?').get(conferenciaId, seq);
  }

  historicoItem(id, sequencial) {
    const c = this.buscar(id);
    const item = this.db.prepare('SELECT * FROM conferencia_itens WHERE conferencia_id = ? AND sequencial = ?').get(c.id, Number(sequencial));
    if (!item) throw new ErroRegra('Item não encontrado.', 404);
    const eventos = this.db.prepare('SELECT * FROM conferencia_eventos WHERE conferencia_id = ? AND sequencial = ? ORDER BY id').all(c.id, item.sequencial)
      .map((h) => ({ uuid: h.uuid, tipo: h.tipo, quantidade: h.quantidade_informada, delta: h.delta, totalApos: h.total_apos, codigoLido: h.codigo_lido,
        usuario: h.usuario_nome, dispositivo: h.dispositivo_nome || h.dispositivo_id, lidoEm: h.lido_em, recebidoEm: h.recebido_em }));
    return { item: this.itemJson(item), eventos };
  }

  /** Dados do XML da NF-e (descrição, EAN e unidade do fornecedor) — completa itens não cadastrados. */
  informarXml(sessao, id, { chave, itens } = {}) {
    if (!Array.isArray(itens) || !itens.length) throw new ErroRegra('Nenhum item do XML enviado.');
    return transacao(this.db, () => {
      const c = this.buscar(id);
      if (c.status !== 'ABERTA') throw new ErroRegra('A conferência já foi finalizada.', 409, { codigo: 'FINALIZADA' });
      if (chave && c.chave && String(chave).replace(/\D/g, '') !== c.chave) {
        throw new ErroRegra('O XML é de outra nota fiscal (a chave de acesso não confere).', 422, { codigo: 'CHAVE' });
      }
      const upd = this.db.prepare(`UPDATE conferencia_itens SET descricao_xml = ?, ean_xml = ?, unidade_xml = ?, codigo_fornecedor = COALESCE(?, codigo_fornecedor)
          WHERE conferencia_id = ? AND sequencial = ? AND fora_da_nota = 0`);
      let n = 0;
      for (const i of itens) {
        const seq = numero(i.sequencial);
        if (!Number.isInteger(seq)) continue;
        n += Number(upd.run(texto(i.descricao, 200), texto(i.ean, 20), texto(i.unidade, 10), texto(i.codigoFornecedor, 60), c.id, seq).changes);
      }
      this.db.prepare('UPDATE conferencias SET versao = versao + 1, atualizada_em = ? WHERE id = ?').run(agora(), c.id);
      this.log(sessao, c.id, 'XML_IMPORTADO', { itens: n });
      return { atualizados: n, ...this.detalhe(c.id, sessao) };
    });
  }

  // ------------------------------------------------------------------ finalizar / reabrir

  /**
   * Finaliza a conferência. Com divergência (falta/excesso), só finaliza se o celular confirmar
   * explicitamente (confirmarDivergencias=true), depois de mostrar o resumo ao usuário.
   * Se chegaram leituras novas depois da revisão (versão diferente), pede nova revisão.
   */
  finalizar(sessao, id, { observacao, confirmarDivergencias, versao } = {}) {
    return transacao(this.db, () => {
      const c = this.buscar(id);
      if (c.status !== 'ABERTA') throw new ErroRegra('Esta conferência já está finalizada.', 409, { codigo: 'FINALIZADA' });
      if (this.travaValida(c) && !this.ehDono(c, sessao)) throw this.erroTravada(c, sessao);
      const itens = this.itensDe(c.id);
      const resumo = resumir(itens);
      if (versao !== undefined && versao !== null && Number(versao) !== c.versao) {
        throw new ErroRegra('Chegaram quantidades novas desde a sua revisão. Revise o resumo de novo antes de finalizar.', 409,
          { codigo: 'VERSAO', versao: c.versao, resumo });
      }
      if (!resumo.confere && confirmarDivergencias !== true) {
        throw new ErroRegra(`A conferência tem ${resumo.divergencias} item(ns) com divergência. Confirme para finalizar mesmo assim.`, 409,
          { codigo: 'DIVERGENCIAS', resumo });
      }
      const t = agora();
      const numeroFin = this.db.prepare('SELECT COALESCE(MAX(numero), 0) + 1 n FROM conferencia_finalizacoes WHERE conferencia_id = ?').get(c.id).n;
      const obs = texto(observacao, 1000);
      this.db.prepare(`INSERT INTO conferencia_finalizacoes (conferencia_id, numero, finalizada_em, finalizada_por_id, finalizada_por_nome, dispositivo_id,
          observacao, com_divergencia, resumo_json, itens_json) VALUES (?,?,?,?,?,?,?,?,?,?)`)
        .run(c.id, numeroFin, t, sessao.usuario_id, sessao.usuario_nome, sessao.dispositivo_id, obs, resumo.confere ? 0 : 1,
          JSON.stringify(resumo), JSON.stringify(itens.map((i) => this.itemJson(i))));
      this.db.prepare(`UPDATE conferencias SET status = 'FINALIZADA', finalizada_em = ?, finalizada_por_id = ?, finalizada_por_nome = ?, versao = versao + 1,
          atualizada_em = ?, trava_usuario_id = NULL, trava_usuario_nome = NULL, trava_dispositivo_id = NULL, trava_dispositivo_nome = NULL, trava_ate = NULL WHERE id = ?`)
        .run(t, sessao.usuario_id, sessao.usuario_nome, t, c.id);
      this.log(sessao, c.id, 'FINALIZACAO', { numero: numeroFin, divergencias: resumo.divergencias, faltante: resumo.faltante, excedente: resumo.excedente });
      return { ...this.detalhe(c.id, sessao), finalizacao: this.finalizacao(c.id, numeroFin) };
    });
  }

  finalizacao(id, numeroFin) {
    const c = this.buscar(id);
    const f = numeroFin
      ? this.db.prepare('SELECT * FROM conferencia_finalizacoes WHERE conferencia_id = ? AND numero = ?').get(c.id, Number(numeroFin))
      : this.db.prepare('SELECT * FROM conferencia_finalizacoes WHERE conferencia_id = ? ORDER BY numero DESC LIMIT 1').get(c.id);
    if (!f) throw new ErroRegra('Esta conferência ainda não foi finalizada.', 404);
    const participantes = this.db.prepare('SELECT DISTINCT usuario_nome FROM conferencia_eventos WHERE conferencia_id = ? AND recebido_em <= ? ORDER BY usuario_nome')
      .all(c.id, f.finalizada_em).map((x) => x.usuario_nome);
    return {
      conferencia: this.cabecalho(c),
      numero: f.numero,
      finalizadaEm: f.finalizada_em,
      finalizadaPor: f.finalizada_por_nome,
      observacao: f.observacao,
      comDivergencia: !!f.com_divergencia,
      resumo: JSON.parse(f.resumo_json),
      itens: JSON.parse(f.itens_json),
      participantes,
    };
  }

  /** Reabertura: só explícita, com motivo, por um administrador ou por quem finalizou. */
  reabrir(sessao, id, { motivo } = {}) {
    const m = texto(motivo, 500);
    if (!m || m.length < 5) throw new ErroRegra('Informe o motivo da reabertura (pelo menos 5 letras).');
    return transacao(this.db, () => {
      const c = this.buscar(id);
      if (c.status !== 'FINALIZADA') throw new ErroRegra('A conferência não está finalizada.', 409);
      if (!sessao.admin && c.finalizada_por_id !== sessao.usuario_id) {
        throw new ErroRegra(`Só um administrador ou quem finalizou (${c.finalizada_por_nome}) pode reabrir esta conferência.`, 403);
      }
      const t = agora();
      this.db.prepare(`UPDATE conferencias SET status = 'ABERTA', reaberturas = reaberturas + 1, versao = versao + 1, atualizada_em = ?,
          finalizada_em = NULL, finalizada_por_id = NULL, finalizada_por_nome = NULL WHERE id = ?`).run(t, c.id);
      this.travar(c, sessao);
      this.log(sessao, c.id, 'REABERTURA', { motivo: m });
      return this.detalhe(c.id, sessao);
    });
  }

  // ------------------------------------------------------------------ consultas

  /** Situação das notas no servidor (para a lista de notas do app não mostrar como nova uma nota já conferida). */
  situacaoNotas(notaIds) {
    const ids = [...new Set(String(notaIds || '').split(',').map((s) => Number(s.trim())).filter((n) => Number.isInteger(n) && n > 0))].slice(0, 500);
    if (!ids.length) return { notas: [] };
    const linhas = this.db.prepare(`SELECT * FROM conferencias WHERE nota_id IN (${ids.map(() => '?').join(',')})`).all(...ids);
    return {
      notas: linhas.map((c) => {
        const f = c.status === 'FINALIZADA'
          ? this.db.prepare('SELECT com_divergencia FROM conferencia_finalizacoes WHERE conferencia_id = ? ORDER BY numero DESC LIMIT 1').get(c.id)
          : null;
        const prog = this.db.prepare('SELECT COUNT(*) itens, SUM(CASE WHEN conferido > 0 THEN 1 ELSE 0 END) iniciados FROM conferencia_itens WHERE conferencia_id = ?').get(c.id);
        return {
          notaId: c.nota_id, conferenciaId: c.id, status: c.status, trava: this.infoTrava(c), finalizadaPor: c.finalizada_por_nome,
          finalizadaEm: c.finalizada_em, comDivergencia: f ? !!f.com_divergencia : null, itens: prog.itens, itensIniciados: prog.iniciados ?? 0,
        };
      }),
    };
  }

  listar({ busca, status, start, count } = {}) {
    const ini = Math.max(0, Number(start) || 0);
    const qtd = Math.min(200, Math.max(1, Number(count) || 50));
    const onde = [];
    const args = [];
    const b = String(busca || '').trim();
    if (b) {
      const like = `%${b.replace(/[%_]/g, '')}%`;
      const digitos = b.replace(/\D/g, '');
      onde.push(`(numero_nota LIKE ? OR fornecedor_nome LIKE ? ${digitos.length >= 3 ? 'OR fornecedor_cnpj LIKE ? OR chave LIKE ?' : ''})`);
      args.push(like, like);
      if (digitos.length >= 3) args.push(`%${digitos}%`, `%${digitos}%`);
    }
    if (status && ['ABERTA', 'FINALIZADA'].includes(status)) { onde.push('status = ?'); args.push(status); }
    const where = onde.length ? `WHERE ${onde.join(' AND ')}` : '';
    const total = this.db.prepare(`SELECT COUNT(*) n FROM conferencias ${where}`).get(...args).n;
    const linhas = this.db.prepare(`SELECT * FROM conferencias ${where} ORDER BY atualizada_em DESC LIMIT ? OFFSET ?`).all(...args, qtd, ini);
    return {
      total,
      conferencias: linhas.map((c) => {
        const resumo = resumir(this.itensDe(c.id));
        const f = this.db.prepare('SELECT com_divergencia FROM conferencia_finalizacoes WHERE conferencia_id = ? ORDER BY numero DESC LIMIT 1').get(c.id);
        return { ...this.cabecalho(c), resumo, ultimaFinalizacaoComDivergencia: f ? !!f.com_divergencia : null };
      }),
    };
  }

  logDe(id) {
    const c = this.buscar(id);
    return {
      log: this.db.prepare('SELECT * FROM conferencia_log WHERE conferencia_id = ? ORDER BY id').all(c.id)
        .map((l) => ({ quando: l.quando, usuario: l.usuario_nome, dispositivo: l.dispositivo_id, acao: l.acao, detalhes: l.detalhes ? JSON.parse(l.detalhes) : null })),
    };
  }
}
