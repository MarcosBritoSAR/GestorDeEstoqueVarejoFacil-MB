// Geração do arquivo de coletor para IMPORTAÇÃO de inventário no Varejo Fácil.
//
// Os layouts abaixo NÃO são inventados: foram copiados da configuração de coletores da
// própria conta do Varejo Fácil da loja (tela Estoque > Configuração de coletor,
// /configuracaoColetor/edita/{codigo}, grade "Importação"), lida em 10/12/2026.
// Detalhes e evidências em docs/LAYOUT-COLETOR.md.

export const FORMATOS = {
  CYPHER_T1: {
    codigoVarejo: 1,
    descricao: 'COLETOR CYPHER TIPO 01',
    nomeBase: 'InvCypherT1',
    separador: ';',
    colunas: [
      { campo: 'EAN', tamanho: 14, complemento: '0', direcao: 'ESQUERDA' },
      { campo: 'QUANTIDADE', decimais: 4, sinal: '.' },
    ],
  },
  CYPHER_T2: {
    codigoVarejo: 2,
    descricao: 'COLETOR CYPHER TIPO 02',
    nomeBase: 'InvCypherT2',
    separador: ';',
    colunas: [
      { campo: 'EAN', tamanho: 14, complemento: '0', direcao: 'ESQUERDA' },
      { campo: 'QUANTIDADE', decimais: 4, sinal: '.' },
    ],
  },
  COMPEX_PT20: {
    codigoVarejo: 3,
    descricao: 'COLETOR COMPEX PT-20',
    nomeBase: 'Coletor',
    separador: '|',
    colunas: [
      { campo: 'AVULSO', valor: 'C' },
      { campo: 'EAN', tamanho: 14, complemento: '0', direcao: 'ESQUERDA' },
      { campo: 'QUANTIDADE', decimais: 3, sinal: '.' },
    ],
  },
  PADRAO_PROGRAMADO: {
    codigoVarejo: 4,
    descricao: 'PADRÃO - PROGRAMADO',
    nomeBase: 'Produto',
    separador: ';',
    colunas: [
      { campo: 'EAN', tamanho: 14, complemento: '0', direcao: 'ESQUERDA' },
      { campo: 'QUANTIDADE', decimais: 0, sinal: '.' },
      { campo: 'AVULSO', valor: '' },
    ],
  },
};

export const FORMATO_PADRAO = 'CYPHER_T1';

function arredondar(valor, casas) {
  const f = 10 ** casas;
  return Math.round((valor + Number.EPSILON) * f) / f;
}

/** Formata um campo; devolve { texto } ou { erro }. */
function formatarCampo(coluna, item) {
  if (coluna.campo === 'AVULSO') return { texto: coluna.valor };
  if (coluna.campo === 'EAN') {
    const ean = String(item.ean || '').trim();
    if (!/^\d+$/.test(ean)) return { erro: 'produto sem código de barras numérico (EAN) para exportar' };
    if (ean.length > coluna.tamanho) return { erro: `código de barras com mais de ${coluna.tamanho} dígitos` };
    return { texto: coluna.direcao === 'ESQUERDA' ? ean.padStart(coluna.tamanho, coluna.complemento) : ean.padEnd(coluna.tamanho, coluna.complemento) };
  }
  if (coluna.campo === 'QUANTIDADE') {
    const q = Number(item.quantidade);
    if (!Number.isFinite(q) || q < 0) return { erro: 'quantidade inválida' };
    const arred = arredondar(q, coluna.decimais);
    if (Math.abs(arred - q) > 1e-9) {
      return { erro: `quantidade ${q} tem mais casas decimais do que o formato aceita (${coluna.decimais})` };
    }
    return { texto: arred.toFixed(coluna.decimais).replace('.', coluna.sinal) };
  }
  return { erro: `campo desconhecido ${coluna.campo}` };
}

/**
 * Monta o conteúdo do arquivo. itens: [{ produtoId, descricao, ean, quantidade }]
 * (já consolidados: um item por produto). Devolve { conteudo, linhas, naoExportados }.
 * Regras: um produto por linha, sem duplicidade de produto nem de código de barras,
 * linhas terminadas em CRLF (padrão Windows dos coletores), somente ASCII.
 */
export function gerarArquivo(formatoId, itens) {
  const formato = FORMATOS[formatoId];
  if (!formato) throw new Error(`Formato de coletor desconhecido: ${formatoId}`);
  const linhas = [];
  const naoExportados = [];
  const produtosVistos = new Set();
  const eansVistos = new Map();
  for (const item of itens) {
    if (produtosVistos.has(item.produtoId)) {
      throw new Error(`Produto ${item.produtoId} repetido na consolidação (erro interno).`);
    }
    produtosVistos.add(item.produtoId);
    const partes = [];
    let erro = null;
    for (const coluna of formato.colunas) {
      const r = formatarCampo(coluna, item);
      if (r.erro) { erro = r.erro; break; }
      partes.push(r.texto);
    }
    if (!erro) {
      const ean = String(item.ean).padStart(14, '0');
      if (eansVistos.has(ean)) erro = `mesmo código de barras do produto ${eansVistos.get(ean)}`;
      else eansVistos.set(ean, item.produtoId);
    }
    if (erro) {
      naoExportados.push({ ...item, motivo: erro });
      continue;
    }
    linhas.push({ produtoId: item.produtoId, texto: partes.join(formato.separador) });
  }
  const conteudo = linhas.map((l) => l.texto + '\r\n').join('');
  if (/[^\x20-\x7E\r\n]/.test(conteudo)) throw new Error('Arquivo gerado com caractere fora do padrão ASCII.');
  return { formato, conteudo, linhas, naoExportados };
}

/** Lê de volta um arquivo gerado (usado nos testes e na conferência antes do download). */
export function lerArquivo(formatoId, conteudo) {
  const formato = FORMATOS[formatoId];
  const iEan = formato.colunas.findIndex((c) => c.campo === 'EAN');
  const iQtd = formato.colunas.findIndex((c) => c.campo === 'QUANTIDADE');
  return conteudo.split('\r\n').filter(Boolean).map((linha) => {
    const partes = linha.split(formato.separador);
    if (partes.length !== formato.colunas.length) throw new Error(`Linha fora do layout: "${linha}"`);
    return { ean: partes[iEan], quantidade: Number(partes[iQtd].replace(',', '.')) };
  });
}
