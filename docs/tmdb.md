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

## 3. Parear a TV com o celular

A partir da 1.3.0-beta.4, escolha **Conectar TMDB → Usar QR Code** no fim do tutorial, ou abra o relógio no topo da tela e vá em **Configurações → Catálogo → Token do TMDB**. Na 1.3.0-beta.3, só há a digitação, explicada no fim desta seção. Os títulos de exemplo também abrem a configuração.

1. Conecte o celular à mesma rede doméstica confiável da TV.
2. Escaneie o QR Code do CineOS. Ele abre uma página temporária hospedada na própria TV, com o link para a página oficial de conta/API do TMDB.
3. Copie o API Read Access Token do TMDB (não a API Key mais curta). Volte à página de pareamento, cole o token e toque em **Conectar TV**.
4. O CineOS valida e guarda o token cifrado na TV, depois fecha o servidor de pareamento. Você pode fechar a página no celular.

O QR expira em cinco minutos e vale para um único pareamento bem-sucedido. A conexão HTTP local não é criptografada; não use em Wi-Fi público ou de visitantes. Nunca digite a senha do TMDB na página de pareamento.

Se a rede bloquear a comunicação entre celular e TV, ou se você não conseguir escanear o QR, escolha **Digitar manualmente**. Use o teclado da TV ou o teclado do aplicativo oficial Amazon Fire TV. Não cole o token em chats nem no histórico do terminal.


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
