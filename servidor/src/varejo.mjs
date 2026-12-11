// Conferência de identidade no Varejo Fácil.
// O celular entra no Varejo Fácil (usuário e senha do próprio Varejo Fácil) e manda ao
// servidor só o token de acesso. O servidor pergunta ao Varejo Fácil "quem é o dono deste
// token?" (GET /v1/eumesmo, a mesma chamada que o sistema web do Varejo Fácil usa).
// Assim ninguém consegue se passar por outro usuário, e o servidor nunca vê senhas.

export class ErroIdentidade extends Error {
  constructor(mensagem, status = 401) {
    super(mensagem);
    this.status = status;
  }
}

export async function conferirIdentidade(config, tokenVarejo) {
  const token = String(tokenVarejo || '').trim();
  if (!token) throw new ErroIdentidade('Token do Varejo Fácil não informado.');

  if (config.modoTeste) {
    // Formato aceito somente com MODO_TESTE=1 (testes automatizados): TESTE:<id>:<nome>
    const m = token.match(/^TESTE:(\d+):(.+)$/);
    if (!m) throw new ErroIdentidade('Token de teste inválido.');
    return { id: Number(m[1]), nome: m[2], login: m[2].toUpperCase() };
  }

  let resp;
  try {
    resp = await fetch(`${config.varejoApiUrl}/v1/eumesmo`, {
      headers: { accept: 'application/json', authorization: token },
      signal: AbortSignal.timeout(15000),
    });
  } catch {
    throw new ErroIdentidade('O servidor não conseguiu falar com o Varejo Fácil para conferir seu login. Verifique a internet do computador do servidor.', 503);
  }
  if (resp.status === 401 || resp.status === 403) {
    throw new ErroIdentidade('Login do Varejo Fácil expirado ou inválido. Entre novamente no app.');
  }
  if (!resp.ok) throw new ErroIdentidade(`O Varejo Fácil respondeu HTTP ${resp.status} ao conferir o login.`, 503);
  const dados = await resp.json().catch(() => null);
  if (!dados || !Number.isFinite(Number(dados.id))) {
    throw new ErroIdentidade('Resposta inesperada do Varejo Fácil ao conferir o login.', 503);
  }
  return { id: Number(dados.id), nome: String(dados.nome || dados.username || `Usuário ${dados.id}`), login: dados.username || null };
}
