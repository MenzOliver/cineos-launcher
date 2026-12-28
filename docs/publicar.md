# Publicar uma versão

Para quem mantém o repositório.

## A chave de assinatura

O Android só atualiza um app quando a versão nova tem a mesma assinatura da instalada. **Se a chave se perder, ninguém mais recebe atualização sem desinstalar e perder a biblioteca.** Se ela vazar, outra pessoa pode publicar uma atualização falsa.

- A chave e a senha ficam fora do Git. O `.gitignore` já cobre `keystore.properties`, `*.p12`, `*.jks` e `*.keystore`.
- Guarde uma cópia das duas em outro lugar, como um gerenciador de senhas ou um pendrive.

Para criar uma chave nova, em um fork:

```sh
keytool -genkeypair -storetype PKCS12 -keystore minha-chave.p12 -alias cineos -keyalg RSA -keysize 4096 -validity 10950
```

O build lê a chave de um arquivo `keystore.properties` na raiz:

```properties
storeFile=C:/caminho/para/minha-chave.p12
storePassword=...
keyAlias=cineos
keyPassword=...
```

Sem esse arquivo, o APK sai com a chave de depuração do computador. Ele instala, mas não atualiza uma versão publicada.

## O token do catálogo

O APK oficial traz um token de leitura do TMDB que é do CineOS, para o catálogo abrir sem cadastro. Ele também fica fora do Git. O build lê o token de um arquivo `tmdb.properties` na raiz, que o `.gitignore` já cobre:

```properties
tmdb.readToken=...
```

- Use o **API Read Access Token** de uma chave registrada para o CineOS, não a de uma pessoa. Quem compila o próprio APK usa a própria chave.
- Só o tipo `release` recebe o token. Sem o arquivo, em `debug` ou com `-PisolatedPairingTest=true`, o aplicativo pede o token de quem usa, com títulos de exemplo até lá. Se o arquivo existir sem um token válido, o build para e avisa, sem repetir o que está escrito nele.
- Nunca mostre o valor em commit, registro, captura de tela ou mensagem.
- O build divide o token em partes, cada uma embaralhada com uma máscara (XOR), e o aplicativo as junta ao abrir. O token não aparece como texto no APK, e o R8 também troca os nomes das classes. Depois de compilar, `.\gradlew.bat :app:testReleaseUnitTest` confere se o APK tem o token do arquivo, sem mostrá-lo.
- **O token não é um segredo perfeito.** Isso só afasta robôs e curiosos: quem se dedicar ainda consegue extraí-lo. Se ele for bloqueado, o catálogo para em todas as TVs até sair uma versão com outro, menos para quem cadastrou o próprio.
- Vale o uso gratuito e não comercial, com o logotipo e o aviso do TMDB em **Configurações → Sobre** e nos dois READMEs. Uso comercial precisa de acordo com o TMDB. [Regras do TMDB](https://developer.themoviedb.org/docs/faq)

## Passos

1. Em `app/build.gradle.kts`, some 1 ao `versionCode` e mude o `versionName`.
2. Escreva o que mudou no `CHANGELOG.md`.
3. Compile e confira:

   ```powershell
   .\scripts\Build.ps1 -Release -Lint
   apksigner verify --print-certs app\build\outputs\apk\release\app-release.apk
   ```

   O SHA-256 do certificado precisa ser este:

   ```text
   c253b607d1f7eb8fdd75f48e1e4e1517fbad6e4c9d73720c23a2d3fd2f1607c9
   ```

4. Instale por cima da versão anterior em uma TV e confira se a biblioteca continua lá. Confira também uma instalação nova: o catálogo precisa abrir sem cadastro, e o tutorial não pode pedir token.
5. Renomeie o arquivo para `cineos-VERSAO.apk`, calcule o SHA-256 e crie um Release com a tag `vVERSAO`, o APK e o SHA-256 no texto.
6. Gere um código no [encurtador do Downloader](https://go.aftvnews.com/) para a URL direta do APK da nova Release. Confira o destino e o SHA-256. Atualize o código, a versão e o link nos dois READMEs e nos guias de instalação em português e inglês, inclusive nos prompts para quem não tem computador. Cada código tem um destino fixo.
