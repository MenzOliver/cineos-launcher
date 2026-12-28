# Instalar o CineOS no Fire TV

[English](en/install.md) · **Português**

**Requisitos:** [Fire OS 7 ou superior](../README.pt-BR.md#funciona-na-minha-tv), não Vega OS. Baixe o APK assinado em [Releases oficiais](https://github.com/MenzOliver/cineos-launcher/releases).

## Direto na TV com o Downloader

**Código do Downloader para o CineOS 1.3.0-beta.4** · **`3233628`**

**Link direto da 1.3.0-beta.5, a mais nova** · `https://github.com/MenzOliver/cineos-launcher/releases/download/v1.3.0-beta.5/cineos-1.3.0-beta.5.apk`

A beta.5 abre o catálogo sem cadastro e ainda não tem um código próprio. Para instalá-la pelo Downloader, digite o link no lugar do código. Outro caminho é instalar a beta.4 pelo código e depois a beta.5 por cima, [pelo Obtainium](#atualizações-com-obtainium) ou [pelo computador](#com-computador).

1. Instale o **Downloader** pela Amazon Appstore.
2. Abra **Configurações → Minha Fire TV → Opções do desenvolvedor → Instalar apps desconhecidos** e libere apenas o Downloader. Se o menu estiver oculto, abra **Sobre** e aperte **OK** sete vezes no nome do aparelho.
3. No campo de endereço do Downloader, digite **`3233628`** e selecione **Go**. Aguarde o redirecionamento para o [APK oficial no GitHub](https://github.com/MenzOliver/cineos-launcher/releases/download/v1.3.0-beta.4/cineos-1.3.0-beta.4.apk).
4. Selecione **Instalar** e abra o CineOS. Depois, retire a permissão de instalar apps desconhecidos do Downloader.

O código leva sempre à beta.4. Quem já tem a beta.3 ou a beta.4 instala a versão nova por cima, sem desinstalar, para não perder a biblioteca. Consulte as [Releases oficiais](https://github.com/MenzOliver/cineos-launcher/releases) para ver se há uma versão mais nova.

A [1.3.0-beta.5](https://github.com/MenzOliver/cineos-launcher/releases/tag/v1.3.0-beta.5) passou nos testes em emuladores, mas ainda não foi testada em uma TV de verdade. A [1.3.0-beta.4](https://github.com/MenzOliver/cineos-launcher/releases/tag/v1.3.0-beta.4) foi testada em um Fire TV de verdade, incluindo escanear o QR Code com o celular e passar pelo fluxo de cadastro; o único passo ainda não conferido é o envio final com um token real do TMDB. A [1.3.0-beta.3](https://github.com/MenzOliver/cineos-launcher/releases/tag/v1.3.0-beta.3), testada em um Fire TV Stick de 3ª geração, continua disponível pelo código `4526770`.

## Com computador

1. Na TV, abra **Configurações → Minha Fire TV → Opções do desenvolvedor**. Se não aparecer, abra **Sobre** e aperte **OK** sete vezes no nome do aparelho. Ative **Depuração ADB**.
2. Em **Configurações → Minha Fire TV → Sobre → Rede**, anote o IP. O computador precisa estar na mesma rede.
3. Instale o [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools). Baixe o APK e compare o SHA-256 com as notas da versão (`Get-FileHash <APK>` no Windows ou `shasum -a 256 <APK>` no macOS/Linux).
4. No terminal, substitua o IP e o nome do APK pelos seus:

   ```sh
   adb connect IP_DA_SUA_TV:5555
   adb install -r cineos-1.3.0-beta.5.apk
   ```

   Aceite o pedido de depuração na TV e repita se necessário. Desligue a depuração ADB ao terminar, se não precisar mais dela.

[Guia ADB da Amazon, em inglês](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device.html)

## Deixe o ChatGPT ou o Claude te ajudar

Copie o prompt que corresponde à sua situação e cole no ChatGPT ou no Claude. Não precisa ter experiência técnica.

### Tenho computador (Windows, macOS ou Linux)

```text
Me ajude a instalar o CineOS no meu Fire TV. Tenho computador. Guia oficial: https://github.com/MenzOliver/cineos-launcher/blob/main/docs/instalar.md

Primeiro pergunte qual é o modelo e a versão do Fire OS da minha TV e qual sistema uso no computador. O CineOS requer Fire OS 7 ou superior e não funciona no Vega OS. Se for compatível, me guie um passo de cada vez. Se você tiver acesso ao meu computador e eu autorizar, faça as etapas do PC por mim: baixe o APK assinado apenas na página oficial de Releases do GitHub (incluindo pré-releases), compare o SHA-256 com as notas da versão, instale o Android Platform Tools oficial se necessário, conecte via ADB na minha rede local e instale com adb install -r. Diga exatamente onde apertar na TV para ativar a depuração ADB, descobrir o IP e aceitar a conexão. Nunca desinstale um CineOS existente nem apague dados. Pare se as assinaturas forem diferentes. Depois de abrir o CineOS, me guie pelo tutorial e ajude a desligar a depuração ADB se não precisar mais dela. Não peça senhas ou tokens no chat.
```

### Não tenho computador (TV e celular)

```text
Me ajude a instalar o CineOS usando apenas meu Fire TV, o controle e o celular. Guia oficial: https://github.com/MenzOliver/cineos-launcher/blob/main/docs/instalar.md

Primeiro me ajude a conferir o modelo e a versão do Fire OS da TV. O CineOS precisa do Fire OS 7 ou superior e não funciona no Vega OS. Se for compatível, me guie um passo de cada vez: instale o Downloader pela Amazon Appstore, libere a instalação de apps desconhecidos apenas para o Downloader e me ajude a digitar nele o código 3233628, que baixa o APK oficial do CineOS 1.3.0-beta.4 no GitHub (confira no guia se já há um código mais novo), instalar o APK, abrir o CineOS e seguir o tutorial. Não sugira computador, ADB, sites de APK não oficiais, desativar proteções de segurança ou desinstalar um CineOS existente. Se não puder instalar o Downloader ou a TV for incompatível, explique a limitação. Ajude a retirar a permissão de instalação de apps desconhecidos do Downloader depois. Não peça senhas ou tokens no chat.
```

## Primeiro uso

Abra o CineOS em **Seus apps e canais**. O tutorial ajuda a escolher idioma e país e a conhecer o controle. A partir da 1.3.0-beta.5, os filmes e as séries aparecem sem cadastro. O [seu próprio token do TMDB](tmdb.md) é opcional.

![O tutorial por cima do Início, com a próxima tecla a apertar](imagens/tutorial.jpg)

Para ver de novo, abra o relógio no topo da tela e vá em **Configurações → Tutorial**. Opcionalmente, o [Home on Fire](https://github.com/toolicious/home-on-fire) redireciona o botão Home em aparelhos compatíveis com Fire OS 7 e 8; é um projeto separado.

## Atualizações com Obtainium

O [Obtainium](https://github.com/ImranR98/Obtainium) é o canal de atualização recomendado do CineOS. O README oficial dele explica como instalar no Fire TV. O aviso e a atualização pelo Obtainium ainda não foram testados com o CineOS em um Fire TV de verdade.

1. Instale o Obtainium no Fire TV seguindo as instruções oficiais dele para Fire TV.
2. No Obtainium, adicione a fonte `https://github.com/MenzOliver/cineos-launcher`.
3. Por enquanto o CineOS só tem betas. Para recebê-las, ative **Incluir pré-lançamentos** (*Include prereleases*) nas opções da fonte. Sem isso, o Obtainium não encontra nenhuma versão até sair a primeira estável.
4. Quando aparecer uma atualização, abra o Obtainium, baixe o APK assinado e confirme a instalação por cima. Nunca desinstale o CineOS. O mesmo pacote e certificado de assinatura preservam a biblioteca.

A instalação manual continua disponível em Releases. [Decisões de publicação e pareamento local](release-and-local-pairing-decisions.md).

## Atualizar ou resolver problemas

- Instale a atualização por cima da anterior. **Não desinstale antes:** isso apaga a biblioteca.
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: assinaturas diferentes. Pare para evitar perda de dados.
- `INSTALL_FAILED_OLDER_SDK`: Fire OS 6 ou anterior não é compatível.
- `device unauthorized`: aceite o pedido de depuração na TV.
- ADB não conecta: confira o IP, a rede local e a depuração ADB.
- Sem opções de desenvolvedor ou suporte a apps Android: confira se o aparelho usa Vega OS.

Para desinstalar (e apagar sua biblioteca do CineOS), abra **Configurações → Aplicativos → Gerenciar aplicativos instalados → CineOS → Desinstalar**. A tela inicial da Amazon não é substituída.
