# CineOS

[English](README.md) · **Português**

Launcher para Fire TV que junta os seus aplicativos, um catálogo de filmes e séries e o diário do que você assiste. Tudo o que você registra fica guardado na própria TV.

**O CineOS não é um serviço de streaming.** Ele não hospeda nem transmite nenhum conteúdo. Ele organiza os seus aplicativos e um catálogo, uma lista e um diário do TMDB.

## Instalar

Abra o **Downloader** na TV e digite **`3950314`** para instalar o CineOS **1.3.0-beta.5**. O CineOS precisa do **Fire OS 7 ou mais novo**. **Vega OS não é compatível**. Veja [como liberar a instalação no Fire TV](docs/instalar.md#direto-na-tv-com-o-downloader).

![Início do CineOS, com um filme em destaque e os aplicativos embaixo](docs/imagens/inicio.jpg)

> **Versão beta.** O CineOS foi testado em um único aparelho, o Fire TV Stick de 3ª geração.

## Aperte Home para abrir o CineOS (opcional)

Em aparelhos compatíveis com Fire OS 7 e 8, basta apertar **Home** no controle para sair de um app de streaming e voltar ao dock e à sua lista no CineOS.

Instale o [Home on Fire](https://github.com/toolicious/home-on-fire) e escolha **CineOS** como destino. O Home on Fire é um app separado, opcional e de terceiros. Você também pode configurá-lo para abrir o CineOS ao ligar o Fire TV.

## O que ele faz

- **Início.** Os seus apps em um dock, com recomendações em destaque e fileiras para continuar de onde você parou.
- **Filmes e Séries.** Catálogo do TMDB com busca, gêneros, elenco, filmografia, temporadas e onde assistir no seu país.
- **Biblioteca.** Lista do que você quer ver, notas de 0,5 a 10, favoritos, comentários, progresso e um diário com datas.
- **Assistir.** Abre o serviço de streaming, marca o título como **Assistindo** e, na volta, pergunta se você terminou.
- **Maratonas.** Coleções em ordem de estreia, cronológica ou sua, com um modo sem spoilers.
- **Estatísticas e tempo.** Horas, gêneros e direção de cada ano, e o que cabe no tempo que você tem hoje.
- **Dois idiomas.** Português e inglês. O CineOS acompanha o idioma da TV, e dá para escolher outro nas Configurações.

| | |
| --- | --- |
| ![Fileiras do Início](docs/imagens/fileiras.jpg) | ![Página de uma série](docs/imagens/titulo.jpg) |
| ![Biblioteca](docs/imagens/biblioteca.jpg) | ![Maratona](docs/imagens/maratona.jpg) |

*As capturas usam um catálogo de demonstração. Os títulos, os cartazes e os aplicativos delas são fictícios.*

## Limitações

- **Botão Home.** O Home on Fire redireciona o botão. No Fire OS 7, a troca pode levar até cinco segundos. [Compatibilidade e configuração](https://github.com/toolicious/home-on-fire#compatibility)
- **Desinstalar apaga a biblioteca.** A exportação usa o seletor de arquivos do Android, que o Fire TV não traz. Atualizar por cima mantém tudo.
- **Abrir direto no título.** Funciona na Netflix, no Disney+ e na Apple TV com uma chave gratuita do [Streaming Availability](https://developers.movieofthenight.com). Prime Video e HBO Max abrem só o aplicativo.
- **Catálogo do TMDB.** O APK oficial já vem com um token de leitura do CineOS, para uso não comercial. Se o TMDB o recusar um dia, o catálogo volta com uma versão nova do aplicativo ou com o [seu próprio token](docs/tmdb.md).
- **Títulos que você já guardou** passam aos poucos para o idioma atual, em até cerca de três meses de uso.

## Instalar

**Direto na TV, sem computador.** Abra o **Downloader** e digite **`3950314`** para baixar o CineOS **1.3.0-beta.5**. Veja [como liberar a instalação no Fire TV](docs/instalar.md#direto-na-tv-com-o-downloader).

**Pelo computador.** Baixe o APK em [Releases](../../releases) e siga o [guia de instalação por ADB](docs/instalar.md#com-computador).

Abra o CineOS. A partir da 1.3.0-beta.5, o catálogo funciona na primeira abertura, sem cadastro, e o tutorial só mostra o controle. Quem preferir pode usar o [próprio token do TMDB](docs/tmdb.md).

**Atualizações.** O [Obtainium](docs/instalar.md#atualizações-com-obtainium) é o canal de atualização recomendado. Enquanto o CineOS estiver em beta, ative **Include prereleases** nas opções da fonte. Nunca desinstale o CineOS para atualizar: desinstalar apaga a sua biblioteca.

Depois, veja [como usar com o controle](docs/usar.md).

## Funciona na minha TV?

O CineOS precisa do **Fire OS 7 ou mais novo**. Para conferir, abra **Configurações → Minha Fire TV → Sobre** e veja a versão do sistema.

| Sistema | Funciona? |
| --- | --- |
| Fire OS 7 | Sim. É o do aparelho de teste |
| Fire OS 14 | Deve funcionar. Os testes passaram em um emulador com Android 14, mas falta confirmar em um aparelho |
| Fire OS 8 e 16 | Deve funcionar, mas ninguém confirmou ainda |
| Fire OS 5 e 6 | Não |
| Vega OS (a versão começa com 1 ou 2) | Não. Esse sistema não roda aplicativos Android |

Os aparelhos com Vega OS são o Fire TV Stick 4K Select (2025), o Stick HD de 2ª geração (2026) e o Stick 4K de 3ª geração (2026). [Lista atualizada pelo AFTVnews](https://www.aftvnews.com/these-are-the-fire-tvs-that-dont-support-sideloading-or-downloader-due-to-vega-os/) · [Versões do Fire OS](https://developer.amazon.com/docs/fire-tv/fire-os-overview.html)

Se você testar em outro modelo, conte o resultado em uma issue.

## Privacidade

O CineOS não tem servidor, anúncio nem coleta de uso. A TV conversa só com:

- **TMDB**, para o catálogo e as imagens. Se você vincular a sua conta, também para notas, favoritos e lista.
- **Streaming Availability**, só se você cadastrar a chave, para descobrir o endereço do título que vai abrir.

O catálogo funciona com um token de leitura que vem no aplicativo e é igual para todos. Ele identifica o CineOS, e não você. Se você cadastrar o seu token ou uma chave, eles ficam cifrados na TV com o Android Keystore. O que vem do TMDB fica guardado na TV por no máximo seis meses. Os títulos da sua biblioteca são consultados de novo antes disso, desde que o CineOS seja usado com internet.

Se você quiser usar o seu token, pode cadastrá-lo pelo celular, com um QR Code. Isso usa um servidor HTTP temporário na própria TV, com código único, validade de cinco minutos e sem repasse por servidor remoto. Use apenas uma rede doméstica confiável: a conexão HTTP local não é criptografada.

## Compilar

Precisa de JDK 17 ou 21 e do Android SDK 35. Aponte o SDK em `ANDROID_HOME` ou no arquivo `local.properties`.

```sh
./gradlew :app:assembleDebug
```

O repositório não traz o token do CineOS. O APK que você compila pede o seu, como em [Usar o seu token](docs/tmdb.md), ou recebe um no build, como em [Como publicar uma versão](docs/publicar.md#o-token-do-catálogo).

No Windows, os scripts compilam e instalam na TV:

```powershell
.\scripts\Install-FireTv.ps1 -Device 'IP_DA_SUA_TV' -Build -Release -Start
```

O APK que você compila tem outra assinatura, então não atualiza o que veio de Releases. [Arquitetura](docs/arquitetura.md) · [Design](docs/design.md) · [Como publicar uma versão](docs/publicar.md) · [O que mudou](CHANGELOG.md)

Para acrescentar um idioma, traduza os arquivos de `app/src/main/res/values` em uma pasta `values-xx` e inclua o idioma em `Locality.kt`.

## Licença e créditos

O código está sob a [licença MIT](LICENSE). Fonte, ícones e bibliotecas de outros autores estão em [CREDITOS.md](CREDITOS.md).

<img src="docs/imagens/tmdb.svg" alt="TMDB" width="140">

This application uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.

A disponibilidade nos serviços vem do JustWatch, por meio do TMDB. O CineOS é um projeto independente, sem vínculo com a Amazon, o TMDB, o JustWatch ou os serviços de streaming. Fire TV, Fire OS e os nomes dos serviços são marcas dos seus donos e aparecem aqui só para dizer com o que o CineOS funciona.
