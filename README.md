# Diário de pesagem

Um app para registrar a pesagem semanal da academia, para você e para a sua namorada. O app fica no **GitHub Pages** e os dados num **repositório privado** (`peso-dados`). Não precisa de servidor nem de mensalidade.

## O que ele faz

- **Perfis**: um para cada pessoa, em abas. Cada celular lembra o último perfil usado.
- **Painel**: peso atual, diferença para a pesagem anterior, variação no período, média das últimas 4, menor/maior e quanto falta para a meta.
- **Gráfico** com cada pesagem e uma linha de **tendência** (média das últimas 4), que suaviza a oscilação semanal. Períodos de 3 meses, 6 meses, 1 ano ou tudo.
- **Nova pesagem**: data de hoje já preenchida; é só digitar o peso (ex.: `65,40`).
- **Importar do bloco de notas**: cole as linhas como você anota (`09/01/2026 - peso 67,90`). O app corrige erros comuns (ano digitado errado, espaço no lugar da vírgula) e avisa pesagens muito diferentes das vizinhas.
- **Histórico** com edição, e **Copiar como texto** no mesmo formato do bloco de notas.
- **Funciona offline**: pesagens sem internet ficam na fila e sobem quando a conexão voltar.
- Cada alteração vira um **commit** no `peso-dados`: histórico completo e backup.

## Como instalar (uma vez só)

### 1. Repositório dos dados (PRIVADO)
`peso-dados`, visibilidade **Private**. O app cria o `data.json` sozinho no primeiro uso, se ele não existir.

### 2. Repositório do app (público, só o código)
1. `peso-app`, visibilidade **Public**, com todos os arquivos desta pasta.
2. **Settings → Pages → Source: Deploy from a branch**, branch `main`, pasta `/ (root)`, **Save**.
3. Em 1 ou 2 minutos o app estará em **https://marcelom1.github.io/peso-app/**.

### 3. Tokens de acesso (um por celular)
1. **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token**.
2. Nome: `peso-celular-eu`. Expiration: até 1 ano.
3. **Repository access → Only select repositories** → `peso-dados`.
4. **Permissions → Repository permissions → Contents: Read and write**.
5. Gere e copie o token (começa com `github_pat_`).
6. Repita para `peso-celular-ela`. Se um celular for perdido, você revoga só aquele token.

> Sua namorada não precisa de conta no GitHub: o celular dela usa um token criado na sua conta.

### 4. No celular
1. Abra o endereço do app.
2. Instale na tela inicial:
   - **iPhone (Safari):** Compartilhar → **Adicionar à Tela de Início**.
   - **Android (Chrome):** menu ⋮ → **Instalar app**.
3. Preencha o usuário do GitHub, `peso-dados` e o token, e toque em **Conectar**.

Para só conhecer o app, use **"Só testar (modo demonstração)"**: dados de exemplo salvos só no aparelho.

## Segurança
- Os dados ficam no repositório **privado**. Este repositório público não tem nenhum dado.
- O token fica salvo só no celular e só tem acesso ao `peso-dados`.
- **Baixar backup** (no fim da página) gera uma cópia completa em JSON.
