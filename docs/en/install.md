# Install CineOS on Fire TV

**English** · [Português](../instalar.md)

**Requirements:** [Fire OS 7 or later](../../README.md#does-it-work-on-my-tv), not Vega OS. Download the signed APK from [official Releases](https://github.com/MenzOliver/cineos-launcher/releases).

## On your TV with Downloader

**Downloader code for CineOS 1.3.0-beta.4** · **`3233628`**

**Direct link to 1.3.0-beta.5, the latest** · `https://github.com/MenzOliver/cineos-launcher/releases/download/v1.3.0-beta.5/cineos-1.3.0-beta.5.apk`

Beta.5 opens the catalog without any setup and does not have a code of its own yet. To install it with Downloader, enter the link instead of the code. You can also install beta.4 with the code and then beta.5 over it, [with Obtainium](#updates-with-obtainium) or [from a computer](#with-a-computer).

1. Install **Downloader** from the Amazon Appstore.
2. Go to **Settings → My Fire TV → Developer options → Install unknown apps** and enable only Downloader. If Developer options are hidden, open **About** and press **OK** seven times on the device name.
3. Enter **`3233628`** in Downloader's URL field and select **Go**. Wait for the redirect to the [official APK on GitHub](https://github.com/MenzOliver/cineos-launcher/releases/download/v1.3.0-beta.4/cineos-1.3.0-beta.4.apk).
4. Select **Install** and open CineOS. Then turn off Downloader's permission to install unknown apps.

The code always leads to beta.4. If you already have beta.3 or beta.4, install the new version over it, without uninstalling, so that you keep your library. Check [official Releases](https://github.com/MenzOliver/cineos-launcher/releases) for newer versions.

[1.3.0-beta.5](https://github.com/MenzOliver/cineos-launcher/releases/tag/v1.3.0-beta.5) passed the tests on emulators, but has not been tested on a real TV yet. [1.3.0-beta.4](https://github.com/MenzOliver/cineos-launcher/releases/tag/v1.3.0-beta.4) was tested on a physical Fire TV, including scanning the QR code with a phone and going through the pairing flow; the one step not yet checked is the final submission with a real TMDB token. The previous [1.3.0-beta.3](https://github.com/MenzOliver/cineos-launcher/releases/tag/v1.3.0-beta.3), tested on a 3rd-generation Fire TV Stick, is still available with code `4526770`.

## With a computer

1. On the TV, go to **Settings → My Fire TV → Developer options**. If missing, open **About** and press **OK** seven times on the device name. Enable **ADB debugging**.
2. On the TV, open **Settings → My Fire TV → About → Network** and note the IP address. Connect the computer to the same network.
3. Install [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools). Download the APK and compare its SHA-256 with the release notes (`Get-FileHash <APK>` on Windows or `shasum -a 256 <APK>` on macOS/Linux).
4. In a terminal, replace the IP and APK filename with your own:

   ```sh
   adb connect YOUR_TV_IP:5555
   adb install -r cineos-1.3.0-beta.5.apk
   ```

   Accept the debugging request on the TV; retry if necessary. Disable ADB debugging when finished if you no longer need it.

[Amazon's ADB guide](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device.html)

## Let ChatGPT or Claude help you

Copy the prompt that matches your setup into ChatGPT or Claude. No technical experience required.

### I have a computer (Windows, macOS or Linux)

```text
Help me install CineOS on my Fire TV. I have a computer. Official installation guide: https://github.com/MenzOliver/cineos-launcher/blob/main/docs/en/install.md

First ask me which Fire TV model and Fire OS version I have, and which operating system my computer uses. CineOS requires Fire OS 7 or later and does not work on Vega OS. If compatible, guide me one step at a time. If you can access my computer and I authorize it, do the computer steps yourself: download the signed APK only from the official GitHub Releases page (including pre-releases), compare its SHA-256 with the release notes, install official Android Platform Tools if needed, connect via ADB on my local network and install the APK with adb install -r. Tell me exactly what to press on my TV to enable ADB debugging, find its IP address and approve the connection. Never uninstall an existing CineOS or erase its data. Stop if the signatures differ. Once CineOS opens, guide me through its tutorial and help me disable ADB debugging if I no longer need it. Do not ask me to share passwords or tokens in the chat.
```

### I don't have a computer (TV and phone)

```text
Help me install CineOS using only my Fire TV, its remote and my phone. Official installation guide: https://github.com/MenzOliver/cineos-launcher/blob/main/docs/en/install.md

First help me check my Fire TV model and Fire OS version. CineOS requires Fire OS 7 or later and does not work on Vega OS. If compatible, guide me one step at a time: install Downloader from the Amazon Appstore, enable installation from unknown apps only for Downloader, and help me enter code 3233628 in it, which downloads the official CineOS 1.3.0-beta.4 APK from GitHub (check the guide in case there is a newer code), install the APK, open CineOS and follow its tutorial. Do not suggest a computer, ADB, unofficial APK sites, disabling security protections or uninstalling an existing CineOS. If I cannot install Downloader or my device is incompatible, explain the limitation. Help me turn off Downloader's unknown-app permission afterward. Do not ask me to share passwords or tokens in the chat.
```

## First use

Open CineOS from **Your Apps & Channels**. Its tutorial helps you choose your language and country and learn the remote. From 1.3.0-beta.5 on, movies and series appear without any setup. [Your own TMDB token](tmdb.md) is optional.

![The tutorial over Home, with the next key to press](../imagens/en/tutorial.jpg)

To revisit it, go to **Settings → Tutorial** through the clock at the top of the screen. Optionally, [Home on Fire](https://github.com/toolicious/home-on-fire) can redirect the Home button on supported Fire OS 7 and 8 devices; it is a separate project.

## Updates with Obtainium

CineOS uses [Obtainium](https://github.com/ImranR98/Obtainium) as its recommended update channel. The project's official README has Fire TV installation instructions. Notifications and updates through Obtainium have not been tested with CineOS on a physical Fire TV yet.

1. Install Obtainium from its official project on your Fire TV, following its Fire TV instructions.
2. In Obtainium, add the source `https://github.com/MenzOliver/cineos-launcher`.
3. For now CineOS only has betas. To receive them, turn on **Include prereleases** in the options of the source. Without it, Obtainium finds no version until the first stable one is out.
4. When an update is available, open Obtainium, download the signed CineOS APK and confirm the in-place installation. Never uninstall your existing CineOS. The same package and signing certificate preserve the library.

You can still install manually from Releases. [Release and local pairing decisions](../release-and-local-pairing-decisions.md).

## Update or troubleshoot

- Install updates over the previous version. **Do not uninstall first:** uninstalling erases your library.
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: signatures differ. Stop to avoid losing data.
- `INSTALL_FAILED_OLDER_SDK`: Fire OS 6 or earlier is unsupported.
- `device unauthorized`: approve the debugging request on the TV.
- ADB cannot connect: check the IP, local network and ADB setting.
- No Developer options or Android app support: check whether the device uses Vega OS.

To uninstall (and erase your CineOS library), open **Settings → Applications → Manage Installed Applications → CineOS → Uninstall**. The Amazon home screen is not replaced.
