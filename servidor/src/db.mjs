// Banco de dados central (SQLite embutido no Node.js, arquivo único em dados/estoque.db).
// WAL + synchronous=FULL: cada contagem confirmada ao celular já está gravada em disco.
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';

const MIGRACOES = [
  // v1
  `
  CREATE TABLE inventarios (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    nome TEXT NOT NULL,
    observacao TEXT,
    loja_id INTEGER NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('ABERTO','ENCERRADO','CANCELADO')),
    aberto_em TEXT NOT NULL,
    aberto_por_id INTEGER NOT NULL,
    aberto_por_nome TEXT NOT NULL,
    encerrado_em TEXT,
    encerrado_por_id INTEGER,
    encerrado_por_nome TEXT,
    cancelado_em TEXT,
    cancelado_por_id INTEGER,
    cancelado_por_nome TEXT,
    motivo_cancelamento TEXT
  );
  -- Só pode existir UM inventário aberto por vez.
  CREATE UNIQUE INDEX ux_inventario_aberto ON inventarios(status) WHERE status = 'ABERTO';

  CREATE TABLE produtos (
    produto_id INTEGER PRIMARY KEY,
    descricao TEXT,
    codigo_interno TEXT,
    unidade TEXT,
    ean_exportacao TEXT,
    codigos_json TEXT,
    atualizado_em TEXT NOT NULL
  );

  -- Cada leitura enviada por um celular. Nunca é apagada nem alterada.
  -- uuid = identificador único gerado no celular: garante que um reenvio não conta duas vezes.
  CREATE TABLE contagens (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    uuid TEXT NOT NULL UNIQUE,
    inventario_id INTEGER NOT NULL REFERENCES inventarios(id),
    produto_id INTEGER NOT NULL,
    tipo TEXT NOT NULL CHECK (tipo IN ('CONTAGEM','ESTORNO')),
    estorna_uuid TEXT,
    ean_lido TEXT,
    fator REAL NOT NULL DEFAULT 1,
    quantidade_lida REAL NOT NULL,
    quantidade REAL NOT NULL,
    usuario_id INTEGER NOT NULL,
    usuario_nome TEXT NOT NULL,
    dispositivo_id TEXT NOT NULL,
    dispositivo_nome TEXT,
    lido_em TEXT,
    recebido_em TEXT NOT NULL
  );
  CREATE INDEX ix_contagens_inv_prod ON contagens(inventario_id, produto_id);
  CREATE INDEX ix_contagens_inv_id ON contagens(inventario_id, id);
  CREATE UNIQUE INDEX ux_estorno_unico ON contagens(estorna_uuid) WHERE estorna_uuid IS NOT NULL;

  -- Total consolidado por produto (soma atômica, na mesma transação da contagem).
  CREATE TABLE totais (
    inventario_id INTEGER NOT NULL,
    produto_id INTEGER NOT NULL,
    quantidade REAL NOT NULL,
    registros INTEGER NOT NULL,
    primeira_em TEXT NOT NULL,
    ultima_em TEXT NOT NULL,
    PRIMARY KEY (inventario_id, produto_id)
  );

  CREATE TABLE participantes (
    inventario_id INTEGER NOT NULL,
    usuario_id INTEGER NOT NULL,
    usuario_nome TEXT NOT NULL,
    dispositivo_id TEXT NOT NULL,
    dispositivo_nome TEXT,
    entrou_em TEXT NOT NULL,
    ultimo_contato_em TEXT NOT NULL,
    ultimo_envio_em TEXT,
    pendentes_informados INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (inventario_id, usuario_id, dispositivo_id)
  );

  -- Contagens que chegaram depois do encerramento/cancelamento: guardadas, mas NÃO somadas.
  CREATE TABLE contagens_recusadas (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    uuid TEXT NOT NULL,
    inventario_id INTEGER,
    motivo TEXT NOT NULL,
    dados_json TEXT NOT NULL,
    usuario_id INTEGER,
    dispositivo_id TEXT,
    recebido_em TEXT NOT NULL
  );

  CREATE TABLE exportacoes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    inventario_id INTEGER NOT NULL,
    formato TEXT NOT NULL,
    arquivo TEXT NOT NULL,
    nome_download TEXT NOT NULL,
    produtos INTEGER NOT NULL,
    nao_exportados INTEGER NOT NULL,
    sha256 TEXT NOT NULL,
    gerado_em TEXT NOT NULL,
    gerado_por_id INTEGER NOT NULL,
    gerado_por_nome TEXT NOT NULL,
    link_token TEXT,
    link_expira_em TEXT
  );

  CREATE TABLE sessoes (
    token_hash TEXT PRIMARY KEY,
    usuario_id INTEGER NOT NULL,
    usuario_nome TEXT NOT NULL,
    usuario_login TEXT,
    admin INTEGER NOT NULL,
    dispositivo_id TEXT NOT NULL,
    dispositivo_nome TEXT,
    criada_em TEXT NOT NULL,
    expira_em TEXT NOT NULL
  );

  -- Histórico de todas as operações (auditoria).
  CREATE TABLE auditoria (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    quando TEXT NOT NULL,
    usuario_id INTEGER,
    usuario_nome TEXT,
    dispositivo_id TEXT,
    acao TEXT NOT NULL,
    inventario_id INTEGER,
    detalhes TEXT
  );
  `,
  // v2 — Recebimento e conferência de notas fiscais de entrada (módulo 4).
  // A conferência é SEPARADA do lançamento fiscal: nada aqui movimenta estoque no Varejo Fácil.
  `
  -- Uma linha por nota fiscal (id da nota no Varejo Fácil). Reabrir reaproveita a mesma linha.
  CREATE TABLE conferencias (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    nota_id INTEGER NOT NULL UNIQUE,
    numero_nota TEXT NOT NULL,
    serie TEXT,
    chave TEXT,
    fornecedor_id INTEGER,
    fornecedor_nome TEXT,
    fornecedor_cnpj TEXT,
    data_emissao TEXT,
    data_entrada TEXT,
    situacao_vf TEXT,
    valor_total REAL,
    loja_id INTEGER NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('ABERTA','FINALIZADA')),
    versao INTEGER NOT NULL DEFAULT 1,
    iniciada_em TEXT NOT NULL,
    iniciada_por_id INTEGER NOT NULL,
    iniciada_por_nome TEXT NOT NULL,
    -- Trava: quem está conferindo agora (renovada a cada envio; expira sozinha).
    trava_usuario_id INTEGER,
    trava_usuario_nome TEXT,
    trava_dispositivo_id TEXT,
    trava_dispositivo_nome TEXT,
    trava_ate TEXT,
    finalizada_em TEXT,
    finalizada_por_id INTEGER,
    finalizada_por_nome TEXT,
    reaberturas INTEGER NOT NULL DEFAULT 0,
    atualizada_em TEXT NOT NULL
  );
  CREATE INDEX ix_conf_status ON conferencias(status, atualizada_em);

  -- Itens da nota (vindos do Varejo Fácil e, opcionalmente, do XML) + total conferido.
  -- sequencial >= 1000: item lido que NÃO está na nota (excedente).
  CREATE TABLE conferencia_itens (
    conferencia_id INTEGER NOT NULL REFERENCES conferencias(id),
    sequencial INTEGER NOT NULL,
    item_vf_id INTEGER,
    produto_id INTEGER,
    descricao TEXT,
    descricao_xml TEXT,
    codigo_interno TEXT,
    ean TEXT,
    eans_json TEXT,
    ean_xml TEXT,
    codigo_fornecedor TEXT,
    unidade TEXT,
    unidade_xml TEXT,
    ncm TEXT,
    qtd_embalagens REAL NOT NULL DEFAULT 0,
    itens_por_embalagem REAL NOT NULL DEFAULT 1,
    previsto REAL NOT NULL,
    valor_unitario REAL,
    cadastrado INTEGER NOT NULL DEFAULT 1,
    fora_da_nota INTEGER NOT NULL DEFAULT 0,
    chave_extra TEXT,
    conferido REAL NOT NULL DEFAULT 0,
    registros INTEGER NOT NULL DEFAULT 0,
    ultima_em TEXT,
    PRIMARY KEY (conferencia_id, sequencial)
  );
  CREATE UNIQUE INDEX ux_conf_item_extra ON conferencia_itens(conferencia_id, chave_extra) WHERE chave_extra IS NOT NULL;

  -- Cada quantidade confirmada no celular. uuid UNIQUE: reenvio nunca soma duas vezes.
  -- Nunca é apagada nem alterada. tipo SOMA (+/-) ou DEFINIR (corrige o total do item).
  CREATE TABLE conferencia_eventos (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    uuid TEXT NOT NULL UNIQUE,
    conferencia_id INTEGER NOT NULL REFERENCES conferencias(id),
    sequencial INTEGER NOT NULL,
    tipo TEXT NOT NULL CHECK (tipo IN ('SOMA','DEFINIR')),
    quantidade_informada REAL NOT NULL,
    delta REAL NOT NULL,
    total_apos REAL NOT NULL,
    codigo_lido TEXT,
    usuario_id INTEGER NOT NULL,
    usuario_nome TEXT NOT NULL,
    dispositivo_id TEXT NOT NULL,
    dispositivo_nome TEXT,
    lido_em TEXT,
    recebido_em TEXT NOT NULL
  );
  CREATE INDEX ix_conf_eventos ON conferencia_eventos(conferencia_id, sequencial);

  -- Eventos que chegaram com a conferência já finalizada: guardados, mas NÃO aplicados.
  CREATE TABLE conferencia_eventos_recusados (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    uuid TEXT NOT NULL,
    conferencia_id INTEGER,
    motivo TEXT NOT NULL,
    dados_json TEXT NOT NULL,
    usuario_id INTEGER,
    dispositivo_id TEXT,
    recebido_em TEXT NOT NULL
  );

  -- Fotografia imutável de cada finalização (relatório e histórico).
  CREATE TABLE conferencia_finalizacoes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    conferencia_id INTEGER NOT NULL REFERENCES conferencias(id),
    numero INTEGER NOT NULL,
    finalizada_em TEXT NOT NULL,
    finalizada_por_id INTEGER NOT NULL,
    finalizada_por_nome TEXT NOT NULL,
    dispositivo_id TEXT,
    observacao TEXT,
    com_divergencia INTEGER NOT NULL,
    resumo_json TEXT NOT NULL,
    itens_json TEXT NOT NULL,
    UNIQUE (conferencia_id, numero)
  );
  CREATE TRIGGER tg_finalizacao_imutavel_upd BEFORE UPDATE ON conferencia_finalizacoes
    BEGIN SELECT RAISE(ABORT, 'finalização é imutável'); END;
  CREATE TRIGGER tg_finalizacao_imutavel_del BEFORE DELETE ON conferencia_finalizacoes
    BEGIN SELECT RAISE(ABORT, 'finalização é imutável'); END;
  CREATE TRIGGER tg_evento_imutavel_upd BEFORE UPDATE ON conferencia_eventos
    BEGIN SELECT RAISE(ABORT, 'evento é imutável'); END;
  CREATE TRIGGER tg_evento_imutavel_del BEFORE DELETE ON conferencia_eventos
    BEGIN SELECT RAISE(ABORT, 'evento é imutável'); END;

  -- Log de alterações da conferência (início, trava, transferência, XML, finalização, reabertura).
  CREATE TABLE conferencia_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    conferencia_id INTEGER NOT NULL,
    quando TEXT NOT NULL,
    usuario_id INTEGER,
    usuario_nome TEXT,
    dispositivo_id TEXT,
    acao TEXT NOT NULL,
    detalhes TEXT
  );
  CREATE INDEX ix_conf_log ON conferencia_log(conferencia_id, id);
  `,
];

export function abrirBanco(arquivo) {
  if (arquivo !== ':memory:') fs.mkdirSync(path.dirname(arquivo), { recursive: true });
  const db = new DatabaseSync(arquivo);
  db.exec('PRAGMA journal_mode = WAL');
  db.exec('PRAGMA synchronous = FULL');
  db.exec('PRAGMA foreign_keys = ON');
  db.exec('PRAGMA busy_timeout = 5000');
  db.exec('CREATE TABLE IF NOT EXISTS versao_esquema (versao INTEGER NOT NULL)');
  const atual = db.prepare('SELECT versao FROM versao_esquema').get()?.versao ?? 0;
  for (let v = atual; v < MIGRACOES.length; v++) {
    transacao(db, () => {
      db.exec(MIGRACOES[v]);
      db.exec('DELETE FROM versao_esquema');
      db.prepare('INSERT INTO versao_esquema (versao) VALUES (?)').run(v + 1);
    });
  }
  return db;
}

/** Executa fn numa transação exclusiva (BEGIN IMMEDIATE). Desfaz tudo em caso de erro. */
export function transacao(db, fn) {
  db.exec('BEGIN IMMEDIATE');
  try {
    const r = fn();
    db.exec('COMMIT');
    return r;
  } catch (e) {
    try { db.exec('ROLLBACK'); } catch { /* já desfeita */ }
    throw e;
  }
}
