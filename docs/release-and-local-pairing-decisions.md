# CineOS release and local pairing decisions

Status: approved design. Sections 2 and 3 are implemented since 1.3.0-beta.4. The Obtainium flow of section 1 is documented in the installation guides and still has to be verified on a physical Fire TV.

## 1. Updates through Obtainium

**Decision.** Use [Obtainium](https://github.com/ImranR98/Obtainium) to watch the official [CineOS GitHub repository](https://github.com/MenzOliver/cineos-launcher) and install signed APK updates on compatible Fire TV devices. The user adds the source once, receives notifications, and confirms an in-place installation. Do not promise silent or automatic installation on Fire TV.

**Why.** Users should not need to look up a release, re-download it manually, or reinstall their library. This keeps update distribution on GitHub instead of adding a CineOS server. The Obtainium project documents Fire TV installation; its remote navigation, notifications and actual update behavior on the supported physical Fire TV Stick must still be verified before declaring the flow tested.

**Release discipline.**
- Keep the public Android package ID and release signing certificate unchanged. Securely back up the signing key and its password outside the development PC; never commit or upload them to GitHub.
- Increment Android versionCode for each distributable update. Match the tag and APK versionName, pin the exact source commit for that APK, publish its SHA-256 and signing fingerprint, and attach only the signed distributable APK.
- Test installation and an in-place upgrade on the target Fire TV; never uninstall an existing app to force an incompatible update.
- Stable users must not be offered test versions. Label betas as pre-releases and configure the Obtainium source to exclude them by default. Every release so far, up to 1.3.0-beta.4, is explicitly a pre-release; only beta testers should opt into pre-releases. Do not relabel a beta merely to trigger an update.

## 2. Each user supplies their own TMDB token

**Decision.** Never embed a shared TMDB token in the APK, source, build configuration or public release. Do not proxy TMDB traffic or credentials through a CineOS-operated server. Each user obtains and supplies their own API Read Access Token; store it on the TV through the existing Android Keystore-protected credential store.

**Why.** A token embedded in an APK can be extracted; its revocation would break every installation at once. A proxy would introduce cost, upkeep, central credential handling and a single point of failure, undermining the local-first privacy model. See the [TMDB FAQ](https://developer.themoviedb.org/docs/faq) and [application authentication guide](https://developer.themoviedb.org/docs/authentication-application). TMDB registration requires accepting its terms, and the official registration guidance notes that the page is not optimized for mobile.

## 3. Pair the TMDB token over local Wi-Fi with a QR code

**Decision.** In the TV's token setup, offer a QR pairing flow alongside existing manual entry. When the user starts pairing, CineOS starts a temporary HTTP server bound to its selected local network address. The QR contains the local URL and a cryptographically random, single-use pairing secret, expiring in about five minutes. The phone and TV must share a trusted local network. The phone opens a minimal responsive page served by the TV, links to the official TMDB account/API page, explains how to copy the API Read Access Token and offers a token field. Submit it directly to the TV using POST. The TV verifies the pairing secret, validates the token using the existing TMDB validation path, persists it with the existing protected store, advances the setup UI and stops the server. Failed validation must not save a token or leave the server running beyond the session expiry. Keep the existing manual path as a fallback if the network blocks peer connections.

**Why.** The remote-control token entry is a practical barrier for ordinary users. A phone keyboard eliminates most of the friction without any account or cloud infrastructure. The proposed Companion/Supabase relay was rejected: other people's tokens must never pass through infrastructure we operate.

**Security acceptance requirements.**
- User-initiated pairing only; one active pairing session; unpredictable secret, one successful submission, expiry enforced with a monotonic clock, stop on cancellation, screen exit, backgrounding, network change or expiration.
- Bind only to the selected LAN interface; no public binding, port forwarding, discovery outside the LAN, analytics, third-party resources, or token logging. Validate method, path, Host and origin (no permissive CORS), limit request size and rate, reject replay and concurrent duplicate submissions, send no-store and restrictive browser policy headers. Never place the TMDB token in the URL, QR, query string, logs or browser storage.
- HTTP is not encrypted or authenticated transport. This flow is only for a trusted home LAN; an observer on an untrusted network could see or alter traffic. Clearly disclose that limitation before starting. Do not claim that the one-time secret encrypts the token, and do not expose the server on guest/public networks.
- The page directs users to TMDB's own site for registration. It must never collect their TMDB password, OTP or other account credentials, only the user's API Read Access Token.
- Verify success, wrong/expired secret, replay, concurrent submission, invalid token, timeout, cancel/back/background and actual mobile browser-to-TV pairing. Check the server is no longer reachable after success or exit. Preserve existing library/settings and manual entry.
- Do not publish a new APK until the exact candidate passes tests and is approved for release.

## Ordem de implementação (Português)

1. Documentar estas decisões e os seus motivos antes de alterar o código.
2. Implementar o pareamento por QR Code local para cadastrar o token individual do TMDB, com página temporária na TV, código único, validade de aproximadamente cinco minutos e encerramento automático do servidor.
3. Documentar a configuração do Obtainium: acompanhamento das Releases oficiais, pré-releases separadas, mesma assinatura e versão crescente. Confirmar o funcionamento em Fire TV físico antes de afirmar compatibilidade.
4. Não embutir token, não criar proxy, nem usar Companion/Supabase para transferir credenciais. O token vai diretamente do celular para a TV; armazenamento protegido permanece local. A conexão HTTP local não é criptografada, portanto deve ser usada somente em rede doméstica confiável.
