// Mantém o Supabase acordado: no plano gratuito o projeto é PAUSADO após ~7 dias sem uso.
// Roda a cada 3 dias pelo GitHub Actions (.github/workflows/keepalive.yml).
// Faz uma consulta mínima ao banco usando só a URL e a chave PÚBLICA de app/config.js,
// então não precisa de nenhum segredo. Sem login o Postgres recusa a leitura, mas a
// consulta chega ao banco e conta como atividade.
// Também dá para rodar no seu computador: node scripts/keepalive.mjs
import { readFileSync, writeFileSync } from 'node:fs';

const cfg = readFileSync(new URL('../app/config.js', import.meta.url), 'utf8');
const url = (cfg.match(/supabaseUrl:\s*'([^']+)'/) || [])[1];
const key = (cfg.match(/supabaseKey:\s*'([^']+)'/) || [])[1];

const summary = msg => { if (process.env.GITHUB_STEP_SUMMARY) writeFileSync(process.env.GITHUB_STEP_SUMMARY, `### ${msg}\n`, { flag: 'a' }); };

if (!url || !key) {
  console.log('Modo local (sem Supabase em app/config.js): nada a fazer.');
  process.exit(0);
}

try {
  const res = await fetch(`${url}/rest/v1/user_data?select=user_id&limit=1`, {
    headers: { apikey: key, Authorization: `Bearer ${key}` },
    signal: AbortSignal.timeout(20000),
  });
  const body = await res.text();
  // Sem login, o papel "anon" não tem permissão na tabela (de propósito). O próprio Postgres
  // responde "permission denied" (código 42501): isso prova que a consulta chegou ao banco.
  const deniedByPostgres = res.status === 401 && body.includes('"42501"');
  if (!res.ok && !deniedByPostgres) throw new Error(`HTTP ${res.status}: ${body.slice(0, 200)}`);
  const msg = `✓ Banco respondeu (HTTP ${res.status}${deniedByPostgres ? ', acesso anônimo bloqueado como esperado' : ''}). Projeto ativo.`;
  console.log(msg);
  summary(msg);
} catch (e) {
  const msg = `✗ Supabase não respondeu: ${e.message}. Se o projeto estiver pausado, reative em supabase.com/dashboard.`;
  console.error(msg);
  summary(msg);
  process.exit(1);
}
