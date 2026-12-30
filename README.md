# CineOS

[Português](README.pt-BR.md) · **English**

A launcher for Fire TV that brings together your apps, a movie and series catalog, and a diary of what you watch. Everything you log stays on the TV itself.

**CineOS is not a streaming service.** It does not host or stream any content. It organizes your apps and a TMDB catalog, watchlist and diary.

## Install

Open **Downloader** on the TV and enter **`3950314`** to install CineOS **1.3.0-beta.5**. CineOS requires **Fire OS 7 or later**. **Vega OS is not supported**. See [how to allow installation on Fire TV](docs/en/install.md#on-your-tv-with-downloader).

![CineOS Home, with a featured movie and the apps below](docs/imagens/en/inicio.jpg)

> **Beta version.** CineOS has been tested on a single device, the 3rd generation Fire TV Stick.

## Press Home to open CineOS (optional)

On compatible Fire OS 7 and 8 devices, you can go straight from a streaming app back to your dock and watchlist with one press of **Home** on the remote.

Install [Home on Fire](https://github.com/toolicious/home-on-fire) and choose **CineOS** as the destination. Home on Fire is a separate, optional third-party app. You can also set it to open CineOS when the Fire TV starts up.

## What it does

- **Home.** Your apps in a dock, with featured suggestions and rows to pick up where you left off.
- **Movies and Series.** The TMDB catalog with search, genres, cast, filmographies, seasons and where to watch in your country.
- **Library.** A list of what you want to watch, ratings from 0.5 to 10, favorites, notes, progress and a dated diary.
- **Watch.** Opens the streaming service, marks the title as **Watching** and asks whether you finished when you come back.
- **Marathons.** Collections in release order, chronological order or your own, with a spoiler-free mode.
- **Statistics and time.** The hours, genres and directors of each year, and what fits in the time you have today.
- **Two languages.** Portuguese and English. CineOS follows the TV, and you can choose another language in Settings.

| | |
| --- | --- |
| ![Rows on Home](docs/imagens/en/fileiras.jpg) | ![The page of a series](docs/imagens/en/titulo.jpg) |
| ![Library](docs/imagens/en/biblioteca.jpg) | ![Marathon](docs/imagens/en/maratona.jpg) |

*The screenshots use a demo catalog. Its titles, posters and apps are fictional.*

## Limitations

- **Home button.** Home on Fire redirects the button. On Fire OS 7, the switch can take up to five seconds. [Compatibility and setup](https://github.com/toolicious/home-on-fire#compatibility)
- **Uninstalling erases the library.** Exporting uses the Android file picker, which Fire TV does not include. Installing a new version over the old one keeps everything.
- **Opening right at the title.** Works on Netflix, Disney+ and Apple TV with a free [Streaming Availability](https://developers.movieofthenight.com) key. Prime Video and HBO Max only open the app.
- **The TMDB catalog.** The official APK comes with a read token of CineOS, for non-commercial use. If TMDB ever refuses it, the catalog comes back with a new version of the app or with [your own token](docs/en/tmdb.md).
- **Titles you have already saved** move to the current language little by little, within about three months of use.

## Install

**On your TV, no computer needed.** Open **Downloader** and enter **`3950314`** to download CineOS **1.3.0-beta.5**. See [how to allow installation on Fire TV](docs/en/install.md#on-your-tv-with-downloader).

**From a computer.** Download the APK from [Releases](../../releases) and follow the [ADB installation guide](docs/en/install.md#with-a-computer).

Open CineOS. From 1.3.0-beta.5 on, the catalog works the first time you open it, without any setup, and the tutorial only shows the remote. If you prefer, you can use [your own TMDB token](docs/en/tmdb.md).

**Updates.** [Obtainium](docs/en/install.md#updates-with-obtainium) is the recommended update channel. While CineOS is in beta, turn on **Include prereleases** in the source options. Never uninstall CineOS to update it: uninstalling erases your library.

Then see [how to use it with the remote](docs/en/usage.md).

## Does it work on my TV?

CineOS needs **Fire OS 7 or later**. To check, open **Settings → My Fire TV → About** and look at the system version.

| System | Does it work? |
| --- | --- |
| Fire OS 7 | Yes. It is what the test device runs |
| Fire OS 14 | It should. The tests passed on an emulator with Android 14, but nobody has confirmed it on a device |
| Fire OS 8 and 16 | It should, but nobody has confirmed it yet |
| Fire OS 5 and 6 | No |
| Vega OS (the version starts with 1 or 2) | No. That system does not run Android apps |

The devices with Vega OS are the Fire TV Stick 4K Select (2025), the 2nd generation Stick HD (2026) and the 3rd generation Stick 4K (2026). [Up-to-date list by AFTVnews](https://www.aftvnews.com/these-are-the-fire-tvs-that-dont-support-sideloading-or-downloader-due-to-vega-os/) · [Fire OS versions](https://developer.amazon.com/docs/fire-tv/fire-os-overview.html)

If you try another model, please open an issue and say how it went.

## Privacy

CineOS has no server, no ads and no usage tracking. The TV only talks to:

- **TMDB**, for the catalog and the pictures. If you link your account, also for ratings, favorites and your list.
- **Streaming Availability**, only if you add a key, to find the address of the title that is about to open.

The catalog works with a read token that comes in the app and is the same for everyone. It identifies CineOS, not you. If you enter your own token or a key, they are stored encrypted on the TV with the Android Keystore. What comes from TMDB stays on the TV for six months at most. The titles of your library are asked for again before that, as long as CineOS is used with an internet connection.

If you want to use your own token, it can come from your phone, through a QR code. This uses a temporary local HTTP server on the TV, with a one-time code, a five-minute limit and no cloud relay. Use only a trusted home network: the local HTTP transport is not encrypted.

## Build

You need JDK 17 or 21 and the Android SDK 35. Point to the SDK in `ANDROID_HOME` or in the `local.properties` file.

```sh
./gradlew :app:assembleDebug
```

The repository does not include the CineOS token. The APK you build asks for yours, as in [Use your own token](docs/en/tmdb.md), or gets one at build time, as in [How to publish a version](docs/publicar.md#o-token-do-catálogo), in Portuguese.

On Windows, the scripts build and install on the TV:

```powershell
.\scripts\Install-FireTv.ps1 -Device 'YOUR_TV_IP' -Build -Release -Start
```

An APK you build has a different signature, so it cannot update the one from Releases. In Portuguese: [Architecture](docs/arquitetura.md) · [Design](docs/design.md) · [How to publish a version](docs/publicar.md). In both languages: [What changed](CHANGELOG.md)

To add a language, translate the files in `app/src/main/res/values` into a new `values-xx` folder and add the language to `Locality.kt`.

## License and credits

The code is under the [MIT license](LICENSE). The font, icons and libraries by other authors are listed in [CREDITOS.md](CREDITOS.md).

<img src="docs/imagens/tmdb.svg" alt="TMDB" width="140">

This application uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.

Streaming availability comes from JustWatch, through TMDB. CineOS is an independent project with no ties to Amazon, TMDB, JustWatch or the streaming services. Fire TV, Fire OS and the names of the services are trademarks of their owners and appear here only to say what CineOS works with.
