# Usar com o controle

**Português** · [English](en/usage.md)

| Botão | O que faz |
| --- | --- |
| Setas | Andam pela tela. Parar em uma aba já abre a tela dela |
| **OK** | Abre o item em foco |
| Segurar **OK** | Mostra as opções de um app ou de um título |
| **Voltar** | Desfaz um passo. No Início, volta ao dock |
| **Menu** | Em um app ou cartaz, mostra as opções, como segurar **OK** |

## Barra do topo

Suba a partir do destaque para chegar às abas. À direita ficam a **busca** e o **relógio**, que abre a **Central de Controle**. É nela que estão as **Configurações** do CineOS e os atalhos para a rede, o armazenamento e a tela inicial da Amazon. Segurar **Menu** também abre a Central, quando o foco não está em um app ou cartaz.

## Início

- O dock mostra os seus favoritos ou, sem favoritos, os seis primeiros apps. O destaque traz recomendações e não muda quando você passa pelos apps.
- **Baixo** abre as fileiras. **Cima** leva aos botões do destaque e, de novo, às abas.
- Segure **OK** em um app para favoritar, mover, pôr em uma categoria ou ocultar.

## Títulos

- Segure **OK** em qualquer cartaz para assistir, guardar na lista, registrar ou pôr em uma maratona.
- **Assistir** mostra onde o título está disponível no seu país, começando pelos serviços instalados. Segure **OK** em um serviço para salvar o endereço exato do título.
- **Meu registro** guarda status, nota, favorito, progresso e comentário. Em séries, o progresso é o último episódio que você viu.
- **OK** em alguém do elenco abre a filmografia.

## Depois de assistir

Se você ficar pelo menos cinco minutos no serviço, o CineOS pergunta na volta: **Terminei**, **Vi mais de um episódio**, **Parei no meio** ou **Não assisti**. Terminar registra no diário, avança a série e conclui o item nas maratonas.

## Biblioteca

As abas são **Quero assistir**, **Em andamento**, **Assistidos**, **Favoritos**, **Diário** e **Todos**. Ao lado ficam **Para você**, com sugestões por clima, as **Estatísticas** de cada ano e **Quanto tempo você tem?**, que separa o que cabe na sua noite.

## Maratonas

Crie uma coleção do zero, procure uma franquia, use um modelo pronto ou importe um arquivo. A importação depende de um seletor de arquivos, que o Fire TV não traz de fábrica. O modo sem spoilers esconde o que você ainda não viu.

O arquivo é um JSON de até 256 KiB, com no máximo 60 itens. `kind` é `movie` ou `tv`. `season` e `episode` andam juntos, e `year` e `date` são opcionais. Com `order` em `manual` vale a ordem do arquivo, e em `release`, a de estreia.

```json
{
  "format": "cineos-marathon",
  "version": 1,
  "name": "Minha maratona",
  "description": "Um filme e um episódio",
  "order": "manual",
  "items": [
    { "kind": "movie", "tmdbId": 330459, "title": "Rogue One", "date": "2016-12-14" },
    { "kind": "tv", "tmdbId": 83867, "title": "Andor", "season": 1, "episode": 1 }
  ]
}
```

## Configurações

Abra o relógio no topo da tela e escolha **Configurações**.

- **Plano de fundo:** a arte dos títulos, **Oceano**, **Floresta** ou uma foto sua. A foto depende de um seletor de arquivos.
- **Ordem das telas:** muda a ordem das fileiras e das abas. **OK** pega uma linha, as setas movem e **OK** solta.
- **Aplicativos:** cria categorias e traz de volta os apps que você ocultou.
- **Catálogo:** [token e conta do TMDB](tmdb.md) e a chave para abrir direto no título. Se você escondeu os títulos de exemplo, é aqui que eles voltam.
- **Idioma e país:** português ou inglês, e o país dos seus serviços de streaming e da classificação indicativa. Em **Automático**, vale o da TV. Os títulos que você já guardou continuam no idioma em que foram guardados.
- **Cópia da biblioteca:** exporta e restaura em JSON ou CSV. Depende de um seletor de arquivos, que o Fire TV não traz de fábrica.
- **Fire TV:** atalhos para a tela inicial da Amazon e para as configurações do aparelho.
- **Tutorial:** mostra de novo os primeiros passos.
