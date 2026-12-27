# Arquitetura

Um aplicativo Android nativo, em Kotlin e Views, com um módulo só. A única dependência é o `kotlinx-coroutines-android`. O alvo de desempenho é um Fire TV Stick de 3ª geração, com cerca de 1 GB de memória e Android 9.

## Decisões

| Área | Decisão e motivo |
| --- | --- |
| Interface | Views, sem biblioteca de interface. `Stage` é a estrutura de todas as telas: recebe as setas, conhece as zonas de foco e move as fileiras como uma peça só. `Shelf` recicla os cartões ao redor da tela, `ArtCard` pinta cada cartão em uma única view, `SceneView` cuida do fundo, `TabStrip` das abas e `Sheet` dos painéis de opções. |
| Primeiro quadro | O dock aparece antes de qualquer consulta à rede ou ao banco. O resto do Início carrega depois do primeiro quadro. |
| Dados locais | SQLite para registros, sessões e maratonas. `SharedPreferences` para a organização do launcher. `AtomicFile` para o último inventário de apps. |
| Rede | HTTPS com tempo limite, cache de metadados de 8 MiB e até três consultas ao mesmo tempo. Uma falha adia as próximas tentativas, e o cache antigo cobre a espera. |
| Imagens | Só os cartões próximos da tela pedem arte. O disco guarda até 48 MiB. A decodificação usa duas linhas de execução com prioridade menor que a do desenho. |
| Apps | `AppInventory` consulta `LEANBACK_LAUNCHER` e `LAUNCHER` e só relista quando o Android informa uma mudança. |

## Pacotes

| Pacote | O que tem |
| --- | --- |
| `apps` | Inventário, favoritos, ordem, categorias e fundos |
| `catalog` | Cliente do TMDB, telas de catálogo, título, pessoa, busca e recomendações |
| `personal` | Banco da biblioteca, diário, estatísticas, progresso das séries e cópias |
| `marathon` | Coleções, modelos prontos e importação |
| `streaming` | Serviços, endereços dos títulos e a pergunta **Terminou?** |
| `ui` | Estrutura das telas, foco, movimento, vidro e componentes |

O `namespace` do código é `br.com.cineos.launcher`, e o identificador do aplicativo é `io.github.menzoliver.cineos`.

## Idioma e país

`Locality` guarda a escolha e, sem escolha, acompanha a TV. `CinemaActivity` abre cada tela com os textos desse idioma e a refaz quando ele muda. O TMDB recebe o mesmo idioma e o país. Os textos em português ficam em `values`, os em inglês em `values-en`, e `Dates` escreve as datas dos dois jeitos.

Os gêneros ficam salvos na TV sempre com o nome em português, e `genreName` traduz na hora de mostrar. Assim, trocar de idioma não divide um gênero em dois.

## Títulos de exemplo

Sem token, `Examples` entrega 14 títulos inventados, com artes que vêm no aplicativo. Eles têm ID negativo e passam pelas mesmas portas do `TmdbRepository`, então as telas são as de verdade. Só aparecem onde não há nada real para mostrar, não abrem página e nunca são gravados.

O token entra por `TmdbSetup`, com o controle ou pelo celular. Pelo celular, `TmdbPairingDialog` mostra o QR Code e mantém um `LocalPairingServer` no endereço da TV na rede da casa só enquanto a janela está aberta: por até cinco minutos, para um único token aceito. Fechar a janela, sair do CineOS ou trocar de rede encerra o servidor. Nos dois caminhos o `TmdbRepository` confere o token no TMDB antes de guardar, e o `Tour` avança quando ele chega.

## Biblioteca

- Um título é identificado pelo tipo e pelo ID do TMDB. O registro guarda uma cópia do nome e do cartaz, para abrir sem rede.
- Cada sessão do diário tem um UUID e uma data. Marcar como assistido, criar a sessão e atualizar o progresso acontecem na mesma transação.
- A nota vai de 0,5 a 10, em décimos. O TMDB só aceita múltiplos de 0,5. Por isso 7,7 vai para lá como 7,5, e a volta não apaga a nota exata.
- O JSON de cópia tem versão e guarda registros, sessões e maratonas. A restauração valida o arquivo inteiro, tem limite de 4 MiB e mescla com o que já existe. Em conflito, vale o que está na TV.

## Conta do TMDB

A autorização abre no navegador do Fire TV. A sessão fica cifrada com uma chave do Android Keystore, separada da chave do token. Cada mudança de nota, favorito ou lista e a sua entrada na fila de envio são gravadas juntas. Um campo com envio pendente mantém o valor da TV.

## Recomendações

O cálculo roda na TV, com notas, sessões, lista, maratonas e recusas. `HomePicks` mantém sete destaques e dezesseis sugestões. Cada uma fica uma semana, então a tela muda um pouco por dia. O que você viu, guardou ou recusou não aparece.

## Assistir

`NowWatching` lembra o que **Assistir** abriu e o estado anterior do registro. Depois de cinco minutos fora, `FinishedSheet` pergunta se terminou. **Não assisti** devolve o registro ao que era.

`StreamingLinks` procura o endereço do título no Streaming Availability, guarda só os endereços e conta as consultas do mês. Sem chave, nada é consultado.

| Serviço | Abre no título? |
| --- | --- |
| Netflix, Disney+, Apple TV | Sim, com a chave ou com um endereço salvo por você |
| YouTube | Só com um endereço salvo por você |
| Stremio | Sim, pelo código do IMDb que o TMDB informa |
| Prime Video, HBO Max | Não. Os apps recusaram os endereços no aparelho de teste |

## Limites do Fire OS

- O evento do botão Home é do sistema. O CineOS se apresenta como app de TV comum, e outro app precisa redirecionar o botão.
- O Fire OS 7 corresponde à API 28. Tudo o que roda na TV precisa funcionar nela.
- O Fire TV não traz seletor de arquivos nem serviços do Google.

## Testes

`MarathonCheck` é uma instrumentação que usa uma base separada e não toca na sua biblioteca. Com uma TV ou um emulador conectado:

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w io.github.menzoliver.cineos.test/br.com.cineos.launcher.personal.MarathonCheck
```

O argumento `-e suite` escolhe uma parte: `package-nine`, `streaming-ux`, `streaming-window`, `finished-window` ou `tour-window`. As três últimas abrem o app na tela.

No Windows, `scripts/Test-Focus.ps1` aperta as teclas do controle e mostra onde o foco parou, e `scripts/Measure-FireTv.ps1` mede a abertura e a memória.
