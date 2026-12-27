# Criar o token gratuito do TMDB

**Português** · [English](en/tmdb.md)

O catálogo do CineOS vem do [TMDB](https://www.themoviedb.org), um banco de dados de filmes e séries mantido pela comunidade. Cada pessoa usa o próprio token. Ele é gratuito para uso pessoal, não comercial. [Regras do TMDB](https://developer.themoviedb.org/docs/faq)

## 1. Pedir o acesso

Faça no computador ou no celular.

1. Crie uma conta em [themoviedb.org/signup](https://www.themoviedb.org/signup) e confirme o e-mail.
2. Abra [Configurações → API](https://www.themoviedb.org/settings/api).
3. Peça uma chave de uso pessoal e aceite os termos.
4. Preencha o formulário. O TMDB pede o tipo de uso, um nome, um endereço e um resumo. Você pode responder algo assim:
   - **Nome:** CineOS
   - **Endereço:** o deste repositório
   - **Resumo:** Uso pessoal do CineOS, um launcher de código aberto para Fire TV, para ver o catálogo na minha TV.

## 2. Copiar o token certo

A mesma página passa a mostrar dois códigos. O CineOS usa o **API Read Access Token**, que é o longo e começa com `eyJ`. A **API Key**, de 32 caracteres, não funciona aqui.

O token dá acesso ao TMDB em seu nome. Não publique nem envie para outras pessoas.

## 3. Cadastrar na TV

Na primeira vez, o tutorial tem um botão para isso. Depois, suba até a barra do topo do CineOS, abra o **relógio** e escolha **Configurações → Catálogo → Token do TMDB**. Enquanto não há token, os títulos de exemplo também têm o botão **Cadastrar o TMDB**. Preencha o campo e escolha **Conectar**. O token é longo, então vale evitar o teclado da tela:

- **Pelo celular.** O app **Amazon Fire TV**, no Android e no iPhone, tem um teclado. Copie o token no celular, deixe o campo aberto na TV e cole.
- **Pelo computador.** Se você já instalou por ADB, deixe o campo aberto na TV e envie o token:

  ```sh
  adb shell input text 'COLE_O_TOKEN_AQUI'
  ```

O CineOS testa o token na hora e o guarda cifrado na TV. Se você atualizar o app, ele continua lá.

## Opcional: sua conta do TMDB

Em **Configurações → Catálogo → Conta TMDB**, você pode vincular a sua conta para que notas, favoritos e lista valham na TV e no site. A autorização abre no navegador do Fire TV. O diário, os comentários e as maratonas ficam só na TV.

## Opcional: abrir direto no título

Com uma chave gratuita do [Streaming Availability](https://developers.movieofthenight.com), **Assistir** abre a página do título na Netflix, no Disney+ e na Apple TV. Cadastre em **Configurações → Catálogo → Abrir no título certo**. O CineOS para em 950 consultas por mês, um pouco antes do limite gratuito.

## Se não funcionar

| Mensagem na TV | O que fazer |
| --- | --- |
| Cole o API Read Access Token completo | O texto tem espaço ou quebra de linha. Copie de novo |
| O TMDB recusou o token | Confira se é o token longo, e não a API Key de 32 caracteres |
| Sem conexão com o TMDB | Confira a internet da TV |
| O TMDB limitou as consultas | Espere um minuto e tente outra vez |
