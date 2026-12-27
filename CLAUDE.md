# Instruções para o Claude

- O app se chama **Academia** (antes "Diário de pesagem"). A pesagem semanal é a primeira parte; outras podem entrar depois.
- O GitHub Pages publica o `main`; é assim que a mudança chega aos celulares.
- Ao mudar arquivos das telas, aumente a versão do cache em `sw.js` (`academia-vN`) para os celulares pegarem a atualização.
- Os dados ficam no Firebase (projeto `academia-dados`). O repositório `academia-dados` está aposentado:
  só guarda a cópia do dia da migração e a chave do APK. Não editar o `data.json`.
- O app Android fica em `android/` (pacote `br.marcelo.academia`); cada mudança nela gera um APK nas Releases deste repositório.
- A chave do APK tem o alias `peso` (foi criada com o nome antigo); não trocar, senão as atualizações não instalam por cima.
- Samsung Health: o app Android fala com o Health Connect (`android/.../Health.kt`, em Kotlin; o resto é Java).
  Grava as pesagens do perfil de quem usa o celular (clientRecordId `academia_<perfil>_<data>`) e lê gordura
  corporal e metabolismo basal, que ficam nas pesagens como `gord` (%) e `tmb` (kcal/dia).
  Também lê a atividade do relógio, guardada em `atividade/<perfil>_<data>` {steps, kcal, rhr, hrmin, vo2, ex:[{t,min,h}]}.
- Sincronização automática (`BgSync.kt`, WorkManager a cada ~3 h): com o app fechado, lê o relógio e grava no
  Firestore pela API REST, com o refresh token do Firebase que a página passa em `Android.bgSetup` (fica só no celular).
  Precisa da permissão de leitura em segundo plano do Health Connect.
- IA: Gemini com a chave grátis de cada celular (localStorage `peso_gkey`, nunca no banco nem no repositório).
  `aiData(P)` monta o resumo dos números da pessoa SEM nome, e-mail ou conta; é isso que vai para a IA.
  Nas perguntas, a IA também pode pedir dados por chamada de função (`aiTools`: pesagens, estatisticas, semanas,
  dias_relogio), sempre só da pessoa escolhida; o app executa no celular e mostra o que ela consultou.
  Perguntas e fechamento do mês no Resumo; comentário curto depois de cada pesagem nova (no Início).
- A biblioteca do Health Connect exige AGP 8.9.1+, compileSdk 36 e Gradle 8.11.1+ (no workflow também).
