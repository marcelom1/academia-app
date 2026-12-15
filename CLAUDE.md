# Instruções para o Claude

- O GitHub Pages publica o `main`; é assim que a mudança chega aos celulares.
- Ao mudar arquivos das telas, aumente a versão do cache em `sw.js` (`peso-vN`) para os celulares pegarem a atualização.
- Os dados ficam no Firebase (projeto `peso-dados`). O repositório `peso-dados` está aposentado:
  só guarda a cópia do dia da migração e a chave do APK. Não editar o `data.json`.
- O app Android fica em `android/`; cada mudança nela gera um APK nas Releases deste repositório.
