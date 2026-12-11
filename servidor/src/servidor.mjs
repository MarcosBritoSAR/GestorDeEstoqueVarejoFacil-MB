// Início do servidor central: node src/servidor.mjs
import { carregarConfig } from './config.mjs';
import { criarAplicacao, VERSAO } from './app.mjs';
import { fazerBackup } from './backup.mjs';

const [maior, menor] = process.versions.node.split('.').map(Number);
if (maior < 22 || (maior === 22 && menor < 13)) {
  console.error(`Este servidor precisa do Node.js 22.13 ou mais novo (instalado: ${process.versions.node}). Baixe em https://nodejs.org (versão LTS).`);
  process.exit(1);
}

const config = carregarConfig();
if (!config.adminIds.length) {
  console.warn('ATENÇÃO: nenhum administrador configurado (ADMIN_VAREJO_USUARIO_IDS no arquivo .env). Ninguém poderá abrir inventários.');
}
const app = criarAplicacao(config);
await app.ouvir();
console.log(`Gestão de Estoque – servidor central v${VERSAO}`);
console.log(`Banco de dados: ${config.arquivoBanco}`);
console.log(`Administradores (IDs de usuário do Varejo Fácil): ${config.adminIds.join(', ') || 'nenhum'}`);
console.log('Endereços para configurar nos celulares:');
for (const e of app.enderecos()) console.log(`   ${e}`);

let saindo = false;
async function sair(sinal) {
  if (saindo) return;
  saindo = true;
  console.log(`\nEncerrando (${sinal})... gravando backup final.`);
  try { fazerBackup(app.db, config, 'desligamento'); } catch (e) { console.error(e.message); }
  await app.fechar();
  process.exit(0);
}
process.on('SIGINT', () => sair('SIGINT'));
process.on('SIGTERM', () => sair('SIGTERM'));
