# Academia

App da academia para você e para a sua namorada. A primeira parte é a **pesagem semanal**; no futuro podem entrar medidas, treinos e cargas.
Mesmo esquema dos apps de finanças e de ordens de serviço: as telas ficam no **GitHub Pages**,
os dados no **Firebase (Firestore)** com login Google, e há um **app Android nativo** que se atualiza sozinho.
Não precisa de servidor nem de mensalidade.

## O que ele faz

- **Perfis**: um para cada pessoa, em abas. Com a conta Google preenchida no perfil, o app já abre no perfil de quem entrou.
- **Painel**: peso atual, diferença para a pesagem anterior, variação no período, média das últimas 4, menor/maior e quanto falta para a meta.
- **Gráfico** com cada pesagem e a linha de **tendência** (média das últimas 4). Períodos de 3 meses, 6 meses, 1 ano ou tudo.
- **Nova pesagem**: data de hoje já preenchida; é só digitar o peso (ex.: `65,40`).
- **Importar do bloco de notas**: cole as linhas como você anota (`09/01/2026 - peso 67,90`). O app corrige erros comuns (ano digitado errado, espaço no lugar da vírgula) e avisa pesagens muito diferentes das vizinhas.
- **Histórico** com edição, e **Copiar como texto** no mesmo formato do bloco de notas.
- **Tempo real e offline**: o que um registra aparece na hora no celular do outro; sem internet, o Firestore guarda e envia depois.
- **Backup**: "Baixar backup" salva um arquivo JSON; "Importar backup" adiciona ou atualiza, sem apagar nada (aceita também o `data.json` antigo do repositório `academia-dados`).

## Onde ficam os dados

- **Firebase**, projeto `academia-dados`: `perfis/<id>` e `pesagens/<perfil>_<AAAA-MM-DD>` (uma pesagem por perfil por dia).
- Só as contas Google listadas nas **regras do Firestore** (no console do Firebase, fora deste repositório) leem ou gravam.
- Os valores de `FIREBASE_CONFIG` no `index.html` não são secretos: quem protege os dados são as regras.
- O repositório `academia-dados` (GitHub, antes `peso-dados`) foi usado só no começo: guarda a cópia do dia da migração e a chave do APK.

## Configurar o Firebase (uma vez)

1. Em <https://console.firebase.google.com> crie o projeto **`academia-dados`** (o Google Analytics pode ficar desligado).
2. **Authentication → Começar → Google → Ativar.** Em *Configurações → Domínios autorizados*, adicione `marcelom1.github.io`.
   Abra de novo o provedor Google e copie o **ID do cliente da Web** (em *Configuração do SDK da Web*): ele vai em `GOOGLE_WEB_CLIENT_ID`.
3. **Firestore Database → Criar banco de dados** (local `southamerica-east1`, modo produção). Na aba **Regras**, cole as regras com os e-mails autorizados e publique.
4. **Configurações do projeto → Seus apps**:
   - **Web (`</>`)**: registre e copie o `firebaseConfig` para `FIREBASE_CONFIG` no `index.html`.
   - **Android**: pacote `br.marcelo.academia` e a impressão digital **SHA-1** da chave do APK (está no `academia-dados`, em `chave-android/`). Sem isso o login com Google no app Android não funciona.

## App Android

A pasta `android/` tem o app: abre as telas do GitHub Pages, faz o login com Google pela janela nativa e oferece as atualizações sozinho.
Cada alteração nela gera um APK novo em **Releases** deste repositório (GitHub Actions).
A chave de assinatura fica nos Secrets do repositório (`ANDROID_KEYSTORE_B64` e `ANDROID_KEYSTORE_PASSWORD`), nunca no código.

## Publicar (GitHub Pages)

**Settings → Pages → Deploy from a branch**, branch `main`, pasta `/ (root)`. O app fica em <https://marcelom1.github.io/academia-app/>.

## Estrutura

```
index.html          o app inteiro (telas, gráfico, Firebase)
vendor/firebase.js  Firebase empacotado (o mesmo dos apps de finanças e de ordens de serviço)
sw.js               funcionamento offline (aumente a versão do cache ao publicar mudanças)
android/            app Android
```
