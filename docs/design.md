# Sala escura

O título em foco ilumina a tela. Essa é a única ideia visual forte do CineOS, e o resto da interface fica quieto em volta dela.

## Base

| Elemento | Valor |
| --- | --- |
| Fundo | `#17130E` |
| Texto | `#EBE1D8`, com `#D3C4B3` nos textos de apoio |
| Âmbar | `#F2BE71`, só para notas e progresso |
| Fonte | Inter, de 400 a 700. O 800 fica para números, como os do Top 10 |
| Vidro | Abas, relógio, dock, painéis e Central de Controle |
| Ícones | Lucide, com traço 2 e na cor do texto. O preenchido indica algo ligado |

As medidas usam a unidade do projeto, em que a tela tem 960 de largura.

## O fundo funciona como uma lente

`SceneView` desenha a imagem do título, com as bordas dissolvidas, e uma cópia muito desfocada dela. Enquanto o foco anda, a imagem se dissolve no próprio desfoque. Quando o foco para, ela volta nítida. A mesma textura preenche o vidro das abas, do dock e dos painéis.

## Foco

- **Foco** é creme cheio com texto escuro em botões, abas e linhas. Em imagens, é um anel creme com zoom de 5 a 7%. Só o foco usa creme cheio.
- **Seleção** é uma superfície leve, no lugar em que o foco estava.
- Todo título, botão, cabeçalho e primeiro cartão começa em x = 48. O cartão em foco espera nessa linha, e a fileira desliza por baixo dele.
- Cada fileira lembra o cartão em que você parou. Em grades, a coluna é mantida.
- No fim de um caminho, o item em foco dá um pequeno toque para o lado, e nada mais se move.
- **Voltar** desfaz um passo por vez e devolve o foco à linha que abriu a página.

## Espaço

Toda distância é um destes valores, que ficam em `Gap`, em `Cinema.kt`: 4, 8, 12, 16, 20, 24, 32 e 48. O que tem relação fica mais perto.

## Movimento

| Movimento | Tempo |
| --- | --- |
| Anel de foco | Imediato |
| Zoom de foco | 150 ms |
| Fileiras | Mola sem oscilação, com resposta de 0,34 s na horizontal e 0,40 s na vertical |
| Painel lateral | 260 ms para entrar, 160 ms para sair |
| Luz e imagem de fundo | 380 ms, depois de o foco parar |

Nenhuma animação bloqueia a próxima tecla. Com as animações do sistema desligadas, nada se move.

## Texto

- Português do Brasil, em frases curtas.
- Nenhuma opção pede um número que a pessoa teria de calcular. Em séries, o progresso é o último episódio visto.
- **Assistir** é sempre o primeiro botão de um título.
- Uma pergunta que apaga algo começa em **Cancelar**.
