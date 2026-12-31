# Ponte JhonFit ↔ Samsung Health

O Jhon Fit é um app web, e o Android só deixa **apps instalados** acessarem dados de saúde. Esta ponte é um app pequeno que faz esse transporte:

```
Samsung Health ⇄ Health Connect (Conexão Saúde) ⇄ Ponte ⇄ Supabase ⇄ Jhon Fit
```

| Sentido | O que passa |
| --- | --- |
| Jhon Fit → Samsung Health | Treinos (nome, horário, duração) e peso. Gordura corporal só quando foi medida, nunca a estimada. |
| Samsung Health → Jhon Fit | Por dia: passos, sono, batimentos (mín., média, máx.), peso e gordura corporal. |

As cargas por exercício continuam só no Jhon Fit. A ponte trabalha com os últimos 30 dias, que é o que o Health Connect libera.

## Instalar

1. No Supabase, **SQL Editor** → cole `supabase/schema.sql` → **Run** (cria a tabela `health_daily`; pode rodar de novo sem medo).
2. No celular, baixe o `.apk` em [Releases](https://github.com/jonyohannbot/JhonFit/releases/latest), toque nele e aceite instalar de fonte desconhecida.
3. Entre com a conta do Jhon Fit e libere todas as permissões.
4. No **Samsung Health → Configurações → Health Connect**, permita leitura e gravação.

Depois disso ela sincroniza ao ser aberta e, em segundo plano, a cada poucas horas (o Android decide a hora exata).

## Regras

- **Sem repetição:** cada registro leva o id do Jhon Fit, então reenviar atualiza em vez de duplicar. Se outro app (ex.: o relógio) já registrou pelo menos metade do horário do treino, a ponte não envia. Se o relógio sincronizar **depois** da ponte, o treino pode aparecer duas vezes no Samsung Health.
- **Apagou no Jhon Fit, apaga lá:** só os registros que a ponte criou. Ela nunca altera dados de outros apps.
- **Peso sem eco:** pesos vindos do Samsung Health entram no Jhon Fit com id `hc-…` e não são enviados de volta.
- **Senha:** não é guardada, só o token da sessão, na área privada do app.
- **Backup:** `health_daily` não entra no backup semanal. Os pesos importados entram, porque passam a fazer parte do histórico.

## Atualizar sem desinstalar (opcional)

O Android só atualiza um app se a assinatura for a mesma. Sem uma chave própria, cada versão sai com uma assinatura diferente e é preciso desinstalar a anterior (nenhum dado se perde, basta entrar de novo). Para resolver de vez, crie uma chave e guarde uma cópia:

```bash
keytool -genkeypair -keystore ponte.jks -alias ponte -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 ponte.jks
```

Em *Settings → Secrets and variables → Actions*, crie `PONTE_KEYSTORE_B64` (o texto do segundo comando) e `PONTE_KEYSTORE_PASSWORD` (a senha). Nunca coloque o `.jks` no repositório.

## Desenvolver

```bash
cd android
./gradlew testReleaseUnitTest assembleRelease   # precisa do Android SDK
```

O endereço e a chave pública do Supabase são lidos de `app/config.js`. `Regras.kt` concentra as decisões e é a parte coberta por testes.
