# Instalar no Fire TV

**Português** · [English](en/install.md)

Antes de começar, confira se a sua TV tem [Fire OS 7 ou mais novo](../README.md#funciona-na-minha-tv).

## 1. Liberar a instalação na TV

1. Abra **Configurações → Minha Fire TV → Opções do desenvolvedor**.
2. Se esse item não aparecer, entre em **Sobre** e aperte **OK** sete vezes sobre o nome do aparelho.
3. Ligue **Depuração ADB** para instalar pelo computador, ou **Instalar apps desconhecidos** para instalar por um app da própria TV.

Os nomes mudam um pouco conforme a versão do sistema. [Passo a passo com imagens, em inglês](https://www.aftvnews.com/how-to-find-show-unhide-reveal-developer-options-on-an-amazon-fire-tv-stick-fire-tv-cube-or-fire-tv-smart-tv/)

## 2. Instalar

### Pelo computador

1. Instale o [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools), que traz o `adb`.
2. Na TV, veja o IP em **Configurações → Minha Fire TV → Sobre → Rede**. A TV e o computador precisam estar na mesma rede.
3. Baixe o APK em [Releases](../../../releases) e rode, trocando o IP e o nome do arquivo:

   ```sh
   adb connect IP_DA_SUA_TV:5555
   adb install -r cineos-1.3.0-beta.3.apk
   ```

4. A TV pergunta se confia no computador. Aceite e repita o comando se ele tiver falhado.

No Windows, o script do repositório faz isso e ainda prepara o app para abrir mais rápido:

```powershell
.\scripts\Install-FireTv.ps1 -Device 'IP_DA_SUA_TV' -Apk .\cineos-1.3.0-beta.3.apk -Start
```

[Conectar ao Fire TV por ADB, em inglês](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device.html)

### Direto na TV

Instale um app que baixe arquivos por endereço, como o Downloader, dê a ele a permissão de instalar apps desconhecidos e abra o endereço do APK que está em Releases.

## 3. Conferir o arquivo

Cada versão em Releases traz o SHA-256 do APK. Para comparar:

```powershell
Get-FileHash .\cineos-1.3.0-beta.3.apk
```

## 4. Primeiro uso

1. Abra o CineOS em **Seus apps e canais**.
2. O tutorial abre sozinho. Nele você troca o idioma e o país, vê o que cada botão faz e cadastra o [token do TMDB](tmdb.md). Até lá, o CineOS mostra títulos de exemplo, inventados, no lugar do catálogo.
3. Se quiser que o botão Home abra o CineOS, instale o [Home on Fire](https://github.com/toolicious/home-on-fire) e escolha o CineOS como destino. Ele é de outro autor, funciona no Fire OS 7 e 8 e tem as próprias instruções. No Fire OS 7, o redirecionamento pode levar até cinco segundos.

![Um passo do tutorial, com o que cada botão do controle faz](imagens/tutorial.jpg)

Para ver o tutorial de novo, abra o relógio no topo da tela e vá em **Configurações → Tutorial**.

Quando terminar, você pode desligar a **Depuração ADB**.

## Atualizar

Instale a versão nova por cima, do mesmo jeito. A biblioteca e as configurações continuam. Não desinstale antes, porque isso apaga tudo.

## Desinstalar

**Configurações → Aplicativos → Gerenciar aplicativos instalados → CineOS → Desinstalar**. A tela inicial da Amazon não é alterada em nenhum momento.

## Se não funcionar

| O que aparece | O que fazer |
| --- | --- |
| `INSTALL_FAILED_OLDER_SDK` | A TV tem Fire OS 6 ou anterior, que não é compatível |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | O CineOS da TV foi assinado por outra chave. É o caso de quem compilou o próprio APK. Desinstalar resolve, mas apaga a biblioteca |
| `device unauthorized` | Aceite o pedido de depuração na tela da TV |
| `adb` não conecta | Confira o IP, a rede e se a **Depuração ADB** está ligada |
| Não existe **Opções do desenvolvedor** com ADB | A TV pode ter Vega OS, que não aceita apps Android |
